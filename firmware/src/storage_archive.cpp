// The ESP32 SD mount is /sd. Use its VFS directly here to distinguish ENOENT
// from I/O failure and to walk names without opening every track.
#include "storage.h"
#include "hike_files.h"
#include "ota_transfer.h"
#include <dirent.h>
#include <errno.h>
#include <initializer_list>
#include <stdio.h>
#include <strings.h>
#include <sys/stat.h>
#include <unistd.h>

namespace storage {
namespace {
#ifdef ARDUINO
constexpr char root[]="/sd";
#else
constexpr char root[]=".";  // native fixture
#endif
constexpr size_t markSize=80;
enum : uint8_t { AVAILABLE=1, DELETED=2, EVICTED=3, FAILED=4, VERIFIED=5 };

struct Path {
  char name[64];
  Path(const char* rel) { snprintf(name,sizeof(name),"%s%s",root,rel); }
  Path(uint32_t id,const char* ext) {
    snprintf(name,sizeof(name),"%s/tracks/%lu.%s",root,(unsigned long)id,ext);
  }
  operator const char*() const { return name; }
};
struct Files {
  char csv[40],bin[40],marksCsv[40],marks[40],alt[40];
  Files(uint32_t id) {
    hikefiles::pathsForHike(id,csv,bin,marksCsv,marks);
    hikefiles::altitudeTrackPath(id,alt);
  }
};

// Independent immutable sidecars. A delete must never overwrite the only
// record of an earlier eviction before the new tombstone is durable.
struct Stamp {
  uint32_t magic,kind,id,revision,endedAt,points,marks,crc;
};
static_assert(sizeof(Stamp)==32,"SD archive sidecar v1");
Stamp stamp(const ArchiveEntry& e,uint8_t kind) {
  Stamp s{0x31415250,kind,e.id,e.revision,e.endedAt,e.pointCount,e.markCount,0};
  s.crc=otawire::crc32(reinterpret_cast<const uint8_t*>(&s),offsetof(Stamp,crc));
  return s;
}
const char* suffix(uint8_t kind) {
  return kind==DELETED ? "del" : kind==EVICTED ? "evc" : "ack";
}
enum Result { ABSENT, PRESENT, ERROR };
Result load(const char* path,void* data,size_t n) {
  FILE* f=fopen(path,"rb");
  if (!f) return errno==ENOENT ? ABSENT : ERROR;
  bool ok=fread(data,1,n,f)==n && fgetc(f)==EOF && !ferror(f);
  return fclose(f)==0 && ok ? PRESENT : ERROR;
}
bool publish(const Stamp& value) {
  Path final(value.id,suffix(value.kind)),temp(value.id,"atp");
  Stamp check{};
  Result r=load(final,&check,sizeof(check));
  if (r!=ABSENT) return r==PRESENT && !memcmp(&value,&check,sizeof(value));
  FILE* f=fopen(temp,"wb");
  if (!f) return false;
  bool ok=fwrite(&value,1,sizeof(value),f)==sizeof(value) && fflush(f)==0 && fsync(fileno(f))==0;
  if (fclose(f)!=0 || !ok) return false;
  return load(temp,&check,sizeof(check))==PRESENT && !memcmp(&value,&check,sizeof(value))
      && rename(temp,final)==0 && load(final,&check,sizeof(check))==PRESENT
      && !memcmp(&value,&check,sizeof(value));
}

bool cleanupMatches(const Stamp& s,bool& pending);
Result tombstone(uint32_t id,ArchiveEntry& e,bool* pending=nullptr) {
  for (uint8_t kind : {DELETED,EVICTED}) {
    Stamp s{};
    Result r=load(Path(id,suffix(kind)),&s,sizeof(s));
    if (r==ABSENT) continue;
    if (r!=PRESENT || s.id!=id || s.kind!=kind || s.magic!=0x31415250 ||
        s.crc!=otawire::crc32(reinterpret_cast<const uint8_t*>(&s),offsetof(Stamp,crc))) return ERROR;
    bool remaining=false;
    if (!cleanupMatches(s,remaining)) return ERROR;
    if (pending) *pending=remaining;
    e.id=id; e.state=kind; e.revision=s.revision; e.endedAt=s.endedAt;
    return PRESENT;
  }
  return ABSENT;
}

bool unlinkIfPresent(const char* path) {
  return unlink(path)==0 || errno==ENOENT;
}
// Remove .end last, so an interrupted cleanup can resume after reboot.
bool cleanup(uint32_t id) {
  if (!id || id==hikeStart() || !sdOk()) return false;
  Files paths(id);
  for (const char* p : {paths.bin,paths.alt,paths.csv,paths.marks,paths.marksCsv})
    if (!unlinkIfPresent(Path(p))) return false;
  return unlinkIfPresent(Path(id,"ack")) && unlinkIfPresent(Path(id,"end"));
}

Result completion(uint32_t id,ArchiveEntry& e,const hike::State* current=nullptr) {
  hike::State s;
  if (current && id==current->id) s=*current;
  else {
    Result r=load(Path(id,"end"),&s,sizeof(s));
    if (r!=PRESENT) return r;
  }
  if (!hike::valid(s) || s.id!=id || s.phase!=hike::ENDED) return ERROR;
  e.id=id; e.revision=s.revision; e.endedAt=s.endedAt;
  return PRESENT;
}

bool erase(uint32_t id,uint32_t revision,bool legacy) {
  if (!sdOk() || !id || hikeStart()==id) return false;
  ArchiveEntry e;
  bool pending=false;
  Result t=tombstone(id,e,&pending);
  if (t==ERROR) return false;
  if (t==ABSENT) {
    Result r=completion(id,e);
    if (r==ERROR || (r==ABSENT && !legacy)) return false;
    e.id=id;
  }
  if (!legacy && revision!=e.revision) return false;
  if (e.state!=DELETED && !publish(stamp(e,DELETED))) return false;
  if (t==PRESENT && !pending && e.revision) return true;
  return cleanup(id);
}

// Select by numeric ID, independent of FAT directory order. Never index
// orphan .csv/.bin files as finished hikes.
bool nextId(uint32_t after,uint32_t& best,bool verifiedOnly) {
  DIR* dir=opendir(Path("/tracks"));
  if (!dir) return false;
  for (;;) {
    errno=0;
    dirent* item=readdir(dir);
    if (!item) break;
    const char* p=item->d_name;
    if (*p<'1'||*p>'9') continue;
    uint64_t id=0;
    while (*p>='0' && *p<='9' && id<=UINT32_MAX) id=id*10+(*p++-'0');
    if (id>UINT32_MAX || id<=after || (best && id>=best)) continue;
    if (verifiedOnly ? !strcasecmp(p,".ack") && id!=hikeStart()
                     : !strcasecmp(p,".end") || !strcasecmp(p,".del") || !strcasecmp(p,".evc"))
      best=uint32_t(id);
  }
  bool ok=errno==0;
  return closedir(dir)==0 && ok;
}

Result count(const char* path,size_t width,uint32_t& records) {
  struct stat st{};
  if (stat(path,&st)!=0) return errno==ENOENT ? ABSENT : ERROR;
  if (!S_ISREG(st.st_mode) || st.st_size<0 || st.st_size%width || uint64_t(st.st_size)>UINT32_MAX)
    return ERROR;
  records=st.st_size/width;
  return PRESENT;
}
// A tombstone can outlive an interrupted cleanup. A later directory scan
// must not treat a different completion or a changed, unverified track as
// the remaining files of that cleanup. Missing files are expected in order.
bool cleanupMatches(const Stamp& s,bool& pending) {
  ArchiveEntry e;
  const auto end=completion(s.id,e);
  if (end==ERROR) return false;
  pending=end==PRESENT;
  if (!pending) return true; // .end is always removed last.
  if (s.revision!=e.revision || s.endedAt!=e.endedAt) return false;
  if (s.kind!=EVICTED) return true;

  Files files(s.id);
  uint32_t points=0,marks=0;
  const auto alt=count(Path(files.alt),proto::POINT_ALT_SIZE,points);
  const auto legacy=count(Path(files.bin),proto::POINT_SIZE,points);
  const auto mark=count(Path(files.marks),markSize,marks);
  if (alt==ERROR || legacy==ERROR || mark==ERROR || (alt==PRESENT && legacy==PRESENT)) return false;
  const bool track=alt==PRESENT || legacy==PRESENT;
  if ((track && points!=s.points) || (mark==PRESENT && marks!=s.marks)) return false;

  Stamp ack{};
  const auto verified=load(Path(s.id,"ack"),&ack,sizeof(ack));
  if (verified==ABSENT) return !track && mark==ABSENT;
  e.pointCount=s.points;
  e.markCount=s.marks;
  const auto expected=stamp(e,VERIFIED);
  return verified==PRESENT && !memcmp(&ack,&expected,sizeof(ack));
}

bool available(uint32_t id,const hike::State* current,ArchiveEntry& e,bool requireVerified=false) {
  if (completion(id,e,current)!=PRESENT) return false;
  Files files(id);
  Result alt=count(Path(files.alt),proto::POINT_ALT_SIZE,e.pointCount);
  if (alt==ERROR) return false;
  e.altitude=alt==PRESENT;
  uint32_t legacyCount=0;
  Result legacy=count(Path(files.bin),proto::POINT_SIZE,legacyCount);
  if (legacy!=(e.altitude ? ABSENT : PRESENT)) return false;
  if (!e.altitude) e.pointCount=legacyCount;
  if (count(Path(files.marks),markSize,e.markCount)!=PRESENT) return false;
  // Once confirmed, even a whole-record truncation must not be presented as
  // a new, shorter track under the same ID/revision.
  Stamp check{},expected=stamp(e,VERIFIED);
  Result r=load(Path(id,"ack"),&check,sizeof(check));
  if (r==ERROR || (r==ABSENT && requireVerified) ||
      (r==PRESENT && memcmp(&check,&expected,sizeof(check)))) return false;
  e.state=AVAILABLE;
  return true;
}
} // namespace

bool deleteHike(uint32_t id) { return erase(id,0,true); }
bool deleteArchive(uint32_t id,uint32_t revision) { return erase(id,revision,false); }

bool archiveInfo(uint32_t id,const hike::State& current,ArchiveEntry& out) {
  out=ArchiveEntry{};
  return id && sdOk() && tombstone(id,out)==ABSENT && available(id,&current,out);
}

ArchiveEntry nextArchive(uint32_t after,const hike::State& current) {
  ArchiveEntry e;
  e.lowSpace=archivePressure();
  uint32_t id=current.phase==hike::ENDED && current.id>after ? current.id : 0;
  if (!sdOk() || !hike::valid(current) || !nextId(after,id,false)) e.state=FAILED;
  else if (id) {
    // The directory scan succeeded. A bad sidecar must not hide newer hikes.
    // FAILED with no ID is reserved for an unreliable directory/card.
    e.id=id;
    bool pending=false;
    Result t=tombstone(id,e,&pending);
    if (t==ERROR || (t==PRESENT && id==current.id) ||
        (t==ABSENT && !available(id,&current,e))) e.state=FAILED;
    if (t==PRESENT && pending && id!=current.id) cleanup(id);
  }
  return e;
}

size_t archiveRead(const ArchiveEntry& e,uint32_t index,uint8_t* out,size_t cap) {
  if (!sdOk() || !out || !e.id || e.state!=AVAILABLE) return 0;
  Files files(e.id);
  const bool mark=index>=e.pointCount;
  if (mark) {
    index-=e.pointCount;
    if (index>=e.markCount) return 0;
  }
  const size_t width=mark ? markSize : e.altitude ? proto::POINT_ALT_SIZE : proto::POINT_SIZE;
  FILE* f=fopen(Path(mark ? files.marks : e.altitude ? files.alt : files.bin),"rb");
  if (!f) return 0;
  uint8_t raw[markSize];
  bool ok=fseek(f,index*width,SEEK_SET)==0 && fread(raw,1,width,f)==width;
  if (fclose(f)!=0 || !ok) return 0;
  size_t len=mark ? raw[0] : width;
  if (len>cap) return 0;
  if (mark) {
    proto::Mark m;
    if (len>=markSize || !proto::decodeMark(raw+1,len,m)) return 0;
  } else {
    proto::Point p;
    if (!proto::decodePoint(raw,len,p)) return 0;
  }
  memcpy(out,raw+(mark?1:0),len);
  return len;
}

bool verifyArchive(uint32_t id,uint32_t revision,const hike::State& current) {
  ArchiveEntry e;
  return archiveInfo(id,current,e) && e.revision==revision && publish(stamp(e,VERIFIED));
}

uint8_t archivePressure() {
  // LIST carries a low-space warning, not a measure of card health.
  // freeMb() conflates a failed read with a verified full volume. Neither
  // a critical-space banner nor a reserve cleanup is justified by IO failure.
  uint32_t mb=0;
  return sdOk() && readFreeMb(mb) ? spacePressure(mb) : 0;
}
bool ensureArchiveReserve() {
  if (!sdOk()) return false;
  uint32_t id=0;
  for (;;) {
    uint32_t free;
    if (!readFreeMb(free)) return false;
    if (free>=100) return true;
    uint32_t after=id;
    id=0;
    if (!nextId(after,id,true) || !id) return false;
    ArchiveEntry e;
    bool pending=false;
    Result t=tombstone(id,e,&pending);
    if (t==ERROR) return false;
    if (t==PRESENT) {
      if (!pending || !cleanup(id)) return false;
      continue;
    }
    if (!available(id,nullptr,e,true)) continue;
    if (!publish(stamp(e,EVICTED)) || !cleanup(id)) return false;
  }
}
} // namespace storage
