#ifndef ARDUINO
#include <unity.h>
#include <filesystem>
#include <fstream>
#include <stdlib.h>
#include "../../src/storage_archive.cpp"

namespace fs=std::filesystem;
static fs::path home,folder;
static uint32_t opened,spaceMb;
static bool card,spaceKnown,simulateReclaim;
namespace storage {
bool sdOk() { return card; }
uint32_t hikeStart() { return opened; }
uint32_t freeMb() { return card && spaceKnown ? spaceMb : 0; }
bool readFreeMb(uint32_t& mb) {
  mb=simulateReclaim && fs::exists("tracks/100.evc") ? 110 : spaceMb;
  return card && spaceKnown;
}
}
using namespace storage;

void setUp() {
  home=fs::current_path();
  char temp[]="/tmp/polymer-sd-XXXXXX";
  folder=mkdtemp(temp);
  fs::current_path(folder);
  fs::create_directory("tracks");
  fs::create_directory("marks");
  card=spaceKnown=true;
  simulateReclaim=false;
  opened=300;
  spaceMb=201;
}
void tearDown() {
  fs::current_path(home);
  fs::remove_all(folder);
}
void writeBytes(const char* path,const void* bytes,size_t n) {
  std::ofstream file(path,std::ios::binary);
  file.write(static_cast<const char*>(bytes),n);
  TEST_ASSERT_TRUE(file.good());
}
hike::State seed(uint32_t id,bool altitude=true) {
  hike::State s;
  s.id=id; s.endedAt=id+20; s.phase=hike::ENDED; s.revision=id+1;
  hike::seal(s);
  writeBytes(Path(id,"end"),&s,sizeof(s));
  Files files(id);
  uint8_t bytes[80]{};
  proto::Point point{}; point.time=id+1;
  auto n=proto::encodePoint(point,bytes,sizeof(bytes),altitude);
  writeBytes(Path(altitude ? files.alt : files.bin),bytes,n);
  proto::Mark mark{}; mark.id=12; mark.time=id+5;
  bytes[0]=proto::encodeMark(mark,bytes+1,sizeof(bytes)-1);
  writeBytes(Path(files.marks),bytes,sizeof(bytes));
  return s;
}

void read_mixed_history_and_nvs_without_switching_live_hike() {
  auto current=seed(opened);
  fs::remove("tracks/300.end"); // interrupted END mirror
  seed(200); seed(99,false);
  auto first=nextArchive(0,current);
  TEST_ASSERT_EQUAL(99,first.id);
  TEST_ASSERT_EQUAL(1,first.pointCount);
  TEST_ASSERT_EQUAL(1,first.markCount);
  uint8_t bytes[80];
  TEST_ASSERT_EQUAL(proto::POINT_SIZE,archiveRead(first,0,bytes,sizeof(bytes)));
  proto::Mark m{};
  auto len=archiveRead(first,1,bytes,sizeof(bytes));
  TEST_ASSERT_TRUE(proto::decodeMark(bytes,len,m));
  TEST_ASSERT_EQUAL(12,m.id);
  TEST_ASSERT_EQUAL(0,archiveRead(first,2,bytes,sizeof(bytes)));
  auto second=nextArchive(first.id,current);
  TEST_ASSERT_EQUAL(200,second.id);
  TEST_ASSERT_EQUAL(proto::POINT_ALT_SIZE,archiveRead(second,0,bytes,sizeof(bytes)));
  TEST_ASSERT_EQUAL(300,nextArchive(200,current).id);
  TEST_ASSERT_EQUAL(0,nextArchive(300,current).state);
  TEST_ASSERT_EQUAL(300,hikeStart());
}

void deletion_survives_retry_and_protects_current() {
  auto current=seed(opened);
  auto older=seed(100);
  TEST_ASSERT_FALSE(deleteHike(opened));
  TEST_ASSERT_FALSE(deleteArchive(opened,current.revision));
  TEST_ASSERT_FALSE(deleteArchive(100,999));
  TEST_ASSERT_TRUE(publish(stamp(nextArchive(0,current),DELETED))); // power loss before unlink
  TEST_ASSERT_EQUAL(2,nextArchive(0,current).state);
  TEST_ASSERT_FALSE(fs::exists("tracks/100.end"));
  TEST_ASSERT_TRUE(deleteArchive(100,older.revision));
  TEST_ASSERT_FALSE(deleteArchive(100,999));
  TEST_ASSERT_TRUE(deleteHike(200));
  TEST_ASSERT_EQUAL(2,nextArchive(100,current).state);
}

void reclaim_only_oldest_verified_and_preserve_eviction_reason() {
  auto current=seed(opened);
  seed(50);
  auto old=seed(100);
  auto recent=seed(200);
  TEST_ASSERT_FALSE(verifyArchive(100,999,current));
  TEST_ASSERT_TRUE(verifyArchive(200,recent.revision,current));
  TEST_ASSERT_TRUE(verifyArchive(100,old.revision,current));
  TEST_ASSERT_TRUE(verifyArchive(100,old.revision,current));
  TEST_ASSERT_TRUE(verifyArchive(opened,current.revision,current));
  spaceMb=100;
  TEST_ASSERT_EQUAL(1,archivePressure());
  TEST_ASSERT_TRUE(ensureArchiveReserve());
  spaceMb=99;
  spaceKnown=false;
  TEST_ASSERT_FALSE(ensureArchiveReserve());
  TEST_ASSERT_TRUE(fs::exists("tracks/100.end"));
  spaceKnown=true;
  simulateReclaim=true;
  TEST_ASSERT_TRUE(ensureArchiveReserve());
  TEST_ASSERT_TRUE(fs::exists("tracks/200.end"));
  simulateReclaim=false;
  TEST_ASSERT_FALSE(ensureArchiveReserve()); // fixture stays low
  TEST_ASSERT_TRUE(fs::exists("tracks/50.end"));
  TEST_ASSERT_TRUE(fs::exists("tracks/300.end"));
  TEST_ASSERT_EQUAL(3,nextArchive(50,current).state);
  TEST_ASSERT_EQUAL(3,nextArchive(100,current).state);
  TEST_ASSERT_TRUE(deleteArchive(100,old.revision));
  TEST_ASSERT_EQUAL(2,nextArchive(50,current).state);
}

void reject_corruption_and_never_report_io_error_as_empty() {
  auto current=seed(opened);
  auto old=seed(100);
  TEST_ASSERT_TRUE(verifyArchive(100,old.revision,current));
  auto e=nextArchive(0,current);
  TEST_ASSERT_EQUAL(1,e.state);
  writeBytes("tracks/100.ack","?",1);
  spaceMb=42;
  TEST_ASSERT_FALSE(ensureArchiveReserve());
  TEST_ASSERT_EQUAL(4,nextArchive(0,current).state);
  TEST_ASSERT_TRUE(fs::exists("tracks/100.end"));
  fs::remove("tracks/100.ack");
  TEST_ASSERT_TRUE(verifyArchive(100,old.revision,current));
  fs::resize_file(static_cast<const char*>(Path(Files(100).alt)),0);
  uint8_t bytes[80];
  TEST_ASSERT_EQUAL(0,archiveRead(e,0,bytes,sizeof(bytes)));
  TEST_ASSERT_EQUAL(4,nextArchive(0,current).state);
  card=false;
  TEST_ASSERT_EQUAL(4,nextArchive(300,current).state);
  TEST_ASSERT_FALSE(deleteHike(100));
}

void bad_sidecar_keeps_its_cursor_but_card_failure_does_not() {
  const auto current=seed(opened);
  seed(100); seed(200);
  writeBytes("tracks/100.end","?",1);
  writeBytes("tracks/200.del","?",1);
  const auto first=nextArchive(0,current);
  TEST_ASSERT_EQUAL(4,first.state);
  TEST_ASSERT_EQUAL(100,first.id);
  const auto second=nextArchive(first.id,current);
  TEST_ASSERT_EQUAL(4,second.state);
  TEST_ASSERT_EQUAL(200,second.id);
  const auto good=nextArchive(second.id,current);
  TEST_ASSERT_EQUAL(1,good.state);
  TEST_ASSERT_EQUAL(opened,good.id);
  TEST_ASSERT_TRUE(fs::exists("tracks/100.end"));
  TEST_ASSERT_TRUE(fs::exists("tracks/200.end"));
  TEST_ASSERT_FALSE(fs::exists("tracks/100.ack"));
  card=false;
  const auto failure=nextArchive(0,current);
  TEST_ASSERT_EQUAL(4,failure.state);
  TEST_ASSERT_EQUAL(0,failure.id);
}

void reserve_never_replays_an_eviction_over_changed_data() {
  const auto current=seed(opened);
  spaceMb=99;
  for(unsigned fault=0;fault<8;fault++) {
    const uint32_t id=200-fault;
    auto old=seed(id,fault%2==0);
    TEST_ASSERT_TRUE(verifyArchive(id,old.revision,current));
    auto e=nextArchive(id-1,current);
    TEST_ASSERT_TRUE(publish(stamp(e,EVICTED))); // power loss before any file was removed
    Files files(id);
    const Path track(fault%2==0?files.alt:files.bin);
    if (fault<=1) fs::resize_file(static_cast<const char*>(track),2*fs::file_size(static_cast<const char*>(track)));
    if (fault==2) fs::resize_file(static_cast<const char*>(Path(files.marks)),1);
    if (fault==3) writeBytes(Path(files.alt),"",0);
    if (fault==4) writeBytes(Path(id,"ack"),"?",1);
    if (fault==5) { ++old.revision; hike::seal(old); writeBytes(Path(id,"end"),&old,sizeof(old)); }
    if (fault==6) { ++old.endedAt; hike::seal(old); writeBytes(Path(id,"end"),&old,sizeof(old)); }
    if (fault==7) writeBytes(Path(id,"end"),"?",1);
    TEST_ASSERT_FALSE(ensureArchiveReserve());
    TEST_ASSERT_TRUE(fs::exists(static_cast<const char*>(track)));
    e=nextArchive(id-1,current);
    TEST_ASSERT_EQUAL(id,e.id);
    TEST_ASSERT_EQUAL(4,e.state);
    TEST_ASSERT_TRUE(fs::exists(static_cast<const char*>(track)));
    TEST_ASSERT_TRUE(fs::exists(static_cast<const char*>(Path(files.marks))));
    TEST_ASSERT_TRUE(fs::exists(static_cast<const char*>(Path(id,"end"))));
  }
}

void completed_cleanup_or_pending_valid_prefix_remains_idempotent() {
  const auto current=seed(opened);
  for(unsigned cut=0;cut<5;cut++) {
    const uint32_t id=100+cut;
    const auto old=seed(id);
    TEST_ASSERT_TRUE(verifyArchive(id,old.revision,current));
    const auto first=nextArchive(id-1,current);
    TEST_ASSERT_TRUE(publish(stamp(first,EVICTED)));
    Files files(id);
    if (cut>=1) fs::remove(static_cast<const char*>(Path(files.alt)));
    if (cut>=2) fs::remove(static_cast<const char*>(Path(files.marks)));
    if (cut>=3) fs::remove(static_cast<const char*>(Path(id,"ack")));
    if (cut>=4) fs::remove(static_cast<const char*>(Path(id,"end")));
    auto e=nextArchive(id-1,current);
    TEST_ASSERT_EQUAL(id,e.id);
    TEST_ASSERT_EQUAL(3,e.state);
    TEST_ASSERT_FALSE(fs::exists(static_cast<const char*>(Path(files.alt))));
    TEST_ASSERT_FALSE(fs::exists(static_cast<const char*>(Path(files.marks))));
    TEST_ASSERT_FALSE(fs::exists(static_cast<const char*>(Path(id,"end"))));
    TEST_ASSERT_EQUAL(3,nextArchive(id-1,current).state);
  }
}

void conflicting_deletion_record_does_not_erase_a_different_revision() {
  const auto current=seed(opened);
  auto old=seed(100);
  TEST_ASSERT_TRUE(publish(stamp(nextArchive(0,current),DELETED)));
  ++old.revision;
  hike::seal(old);
  writeBytes(Path(100,"end"),&old,sizeof(old));
  auto e=nextArchive(0,current);
  TEST_ASSERT_EQUAL(100,e.id);
  TEST_ASSERT_EQUAL(4,e.state);
  TEST_ASSERT_FALSE(deleteArchive(100,old.revision-1));
  TEST_ASSERT_TRUE(fs::exists("tracks/100.end"));
  TEST_ASSERT_TRUE(fs::exists(static_cast<const char*>(Path(Files(100).alt))));
}

void archive_advertises_only_measured_space_warnings() {
  const auto current=seed(opened);
  const auto old=seed(100);
  TEST_ASSERT_TRUE(verifyArchive(old.id,old.revision,current));
  for (uint32_t free : {0u,1u,99u,100u,200u,201u}) {
    spaceMb=free;
    spaceKnown=false;
    const auto unknown=nextArchive(0,current);
    TEST_ASSERT_EQUAL(1,unknown.state); // readable hike, unknown capacity
    TEST_ASSERT_EQUAL(100,unknown.id);
    TEST_ASSERT_EQUAL(0,unknown.lowSpace);
    TEST_ASSERT_FALSE(ensureArchiveReserve());
    TEST_ASSERT_TRUE(fs::exists("tracks/100.end"));
    spaceKnown=true;
    const uint8_t expected=free<100?2:free<=200?1:0;
    TEST_ASSERT_EQUAL(expected,nextArchive(0,current).lowSpace);
    TEST_ASSERT_EQUAL(expected,nextArchive(opened,current).lowSpace);
  }
  card=false;
  const auto missing=nextArchive(0,current);
  TEST_ASSERT_EQUAL(4,missing.state);
  TEST_ASSERT_EQUAL(0,missing.lowSpace);
  TEST_ASSERT_TRUE(fs::exists("tracks/100.end"));
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(archive_advertises_only_measured_space_warnings);
  RUN_TEST(reserve_never_replays_an_eviction_over_changed_data);
  RUN_TEST(completed_cleanup_or_pending_valid_prefix_remains_idempotent);
  RUN_TEST(conflicting_deletion_record_does_not_erase_a_different_revision);
  RUN_TEST(bad_sidecar_keeps_its_cursor_but_card_failure_does_not);
  RUN_TEST(read_mixed_history_and_nvs_without_switching_live_hike);
  RUN_TEST(deletion_survives_retry_and_protects_current);
  RUN_TEST(reclaim_only_oldest_verified_and_preserve_eviction_reason);
  RUN_TEST(reject_corruption_and_never_report_io_error_as_empty);
  return UNITY_END();
}
#endif
