// Exercises the real command case, including BLE publication and the actual SD writer.
namespace {
constexpr int32_t latitude=600346000,longitude=305693000;
uint8_t requestStart(uint32_t hike=hikeId,int32_t lat=latitude,int32_t lon=longitude) {
  uint8_t packet[14]={proto::VERSION,proto::CMD_SET_START};
  const uint32_t fields[]={hike,uint32_t(lat),uint32_t(lon)};
  for(unsigned i=0;i<3;++i) for(unsigned j=0;j<4;++j)
    packet[2+4*i+j]=uint8_t(fields[i]>>(8*j));
  proto::Command c{};
  uint8_t res=proto::decodeCommand(packet,sizeof(packet),c);
  if (res!=proto::ACK_OK) return res;
  switch(c.code) {
#include "start-command.inc"
    default:assert(false);
  }
  return res;
}
void oldStart(bool altitude) {
  g_sdError=g_incompleteRestore=false;
  start(60,10,80,altitude);
  t=5;
  N.now=clockx::now();
  N.src=4;
  N.haveLat=true;
  N.lat=15;
  N.lon=-12;
  P.startAnchor=true;
  P.startLat=N.lat;
  P.startLon=N.lon;
  P.lastPointTime=N.now-1;
  P.measurementGapPending=true;
  g_navigationHike=hikeId;
  navAnchors=sentAnchors=0;
  auto old=point(4);
  old.startAnchor=true;
  old.lat7=150000000;
  old.lon7=-120000000;
  assert(storage::appendPoint(old,{}));
  assert(storage::pointCount()==1 && storage::verifyClosedCheckpoint());
}
void previousIntact() {
  assert(P.startAnchor && P.startLat==15 && P.startLon==-12);
  assert(N.src==4 && N.haveLat && N.lat==15 && N.lon==-12);
  assert(P.lastPointTime==N.now-1 && P.measurementGapPending);
  assert(!sentAnchors && !navAnchors);
}
void saved() {
  assert(P.startAnchor && c7(P.startLat)==latitude && c7(P.startLon)==longitude);
  assert(N.src==4 && N.haveLat && c7(N.lat)==latitude && c7(N.lon)==longitude);
  assert(P.lastPointTime==N.now && !P.measurementGapPending && P.gpsBreakPending);
  assert(!N.spoof && !N.recovering && !N.spoofMask);
  assert(sentAnchors==1 && navAnchors==1);
  assert(storage::pointCount()==2 && storage::verifyClosedCheckpoint());
  const auto p=readAt(1);
  assert(p.startAnchor && !p.src && !p.spoof && !p.spoofMask && !p.uncertain);
  assert(p.lat7==latitude && p.lon7==longitude && p.time==N.now && p.measurementGap);
}
void evidence() {
  oldStart(false);
  SD.refuseFurtherWrites=true;
  auto ack=requestStart();
  printf("manual start refused by SD: ACK=%u old=%d status=%d,%d published=%u nav=%u count=%u\n",
         ack,P.startAnchor,c7(N.lat),c7(N.lon),sentAnchors,navAnchors,storage::pointCount());
  oldStart(true);
  SD.loseWrite=true;
  ack=requestStart();
  printf("silent drop: ACK=%u count=%u binary=%zu published=%u\n",
         ack,storage::pointCount(),SD.data[track].size()/proto::POINT_ALT_SIZE,sentAnchors);
  oldStart(true);
  SD.shortCsv=1;
  ack=requestStart();
  printf("CSV unavailable: ACK=%u live=%d disk=%d blocked=%d\n",
         ack,P.startAnchor,readAt(1).startAnchor,g_sdError);
  oldStart(false);
  for(unsigned i=0;i<5;++i) assert(requestStart()==proto::ACK_OK);
  printf("same-second retries: requested=5 count=%u published=%u\n",storage::pointCount(),sentAnchors);
  fflush(stdout);
}
void preflight(bool altitude) {
  for(unsigned fault=0;fault<11;++fault) {
    oldStart(altitude);
    switch(fault) {
      case 0: H.phase=hike::ENDED; break;
      case 1: H.id++; break;
      case 2: P.recording=false; break;
      case 3: g_sdError=true; break;
      case 4: g_incompleteRestore=true; break;
      case 5: storage::openHike(hikeId+1); break;
      case 6: SD.data[track].push_back(0x7f); break;
      case 7: SD.data[track][2]^=1; break;
      case 8: SD.shortRead=1; break;
      case 9: SD.failSeek=1; break;
      case 10: break;
    }
    const auto files=SD.data;
    const auto attempts=SD.attempts;
    assert(requestStart(fault==10?hikeId+1:hikeId)==proto::ACK_BUSY);
    previousIntact();
    assert(SD.data==files && SD.attempts==attempts);
  }
  oldStart(altitude);
  N.src=1; N.fix=true; N.spoof=false;
  assert(requestStart()==proto::ACK_BUSY);
  assert(!sentAnchors && !navAnchors && N.src==1 && N.fix && storage::pointCount()==1);
  oldStart(altitude);
  P.startAnchor=false;
  N.src=0;
  N.haveLat=false;
  SD.refuseFurtherWrites=true;
  const auto status=makeStatus();
  assert(requestStart()==proto::ACK_BUSY);
  assert(!N.haveLat && !P.startAnchor && makeStatus().lat7==status.lat7 &&
         makeStatus().lon7==status.lon7 && !sentAnchors && !navAnchors);
}

void faults(bool altitude) {
  oldStart(altitude);
  SD.refuseFurtherWrites=true;
  assert(requestStart()==proto::ACK_BUSY);
  previousIntact();
  assert(storage::pointCount()==1 && storage::verifyClosedCheckpoint() && !g_sdError);
  SD.refuseFurtherWrites=false;
  assert(requestStart()==proto::ACK_OK);
  saved();

  const auto width=altitude?proto::POINT_ALT_SIZE:proto::POINT_SIZE;
  for(size_t n=1;n<width;++n) {
    oldStart(altitude);
    SD.partial=n;
    assert(requestStart()==proto::ACK_OK);
    saved();
    assert(SD.data[track].size()==2*width);
  }
  for(unsigned fault=0;fault<6;++fault) {
    oldStart(altitude);
    switch(fault) {
      case 0: SD.shortWrite=1; break;
      case 1: SD.underreport=true; break;
      case 2: SD.shortCsv=1; break;
      case 3: SD.dropOnWrite=1; break;
      case 4: SD.failSeek=2; break;
      case 5: SD.shortRead=2; break;
    }
    assert(requestStart()==proto::ACK_OK);
    saved();
    assert(!g_sdError);
    storage::openHike(hikeId);
    assert(storage::pointCount()==2 && readAt(1).startAnchor);
  }

  // The write reached media, but neither confirmation read worked. Do not
  // publish it, append over it, or erase it. A later reopen recovers the row.
  oldStart(altitude);
  SD.failSeek=2; SD.shortRead=2;
  assert(requestStart()==proto::ACK_BUSY);
  previousIntact();
  assert(g_sdError && storage::pointCount()==1 && !storage::verifyClosedCheckpoint());
  const auto full=SD.data[track];
  assert(full.size()==2*width);
  assert(requestStart()==proto::ACK_BUSY && SD.data[track]==full);
  storage::openHike(hikeId);
  assert(storage::pointCount()==2 && readAt(1).startAnchor && readAt(1).lat7==latitude);

  // The confirmation read failed on a partial prefix. Preserve all bytes
  // and do not let an ordinary point complete someone else's record.
  oldStart(altitude);
  SD.partial=width-1; SD.failSeek=2;
  assert(requestStart()==proto::ACK_BUSY);
  previousIntact();
  const auto partial=SD.data[track];
  assert(g_sdError && partial.size()==2*width-1 && storage::pointCount()==1);
  assert(!storage::appendImmediatePoint(point(6),{}) && SD.data[track]==partial);
}

void queueAndReplay(bool altitude) {
  oldStart(altitude);
  auto camp=point(4);
  P.campN=1;
  assert(proto::encodePoint(camp,P.campBuf[0],proto::POINT_ALT_SIZE,true)==proto::POINT_ALT_SIZE);
  SD.refuseFurtherWrites=true;
  assert(requestStart()==proto::ACK_BUSY);
  previousIntact();
  assert(g_sdError && P.campN==1 && !readAt(1).startAnchor);

  oldStart(altitude);
  N.spoof=true; N.recovering=true; N.spoofMask=spoof::R_JUMP;
  assert(requestStart()==proto::ACK_OK);
  saved();
  const auto writes=SD.attempts;
  for (unsigned i=0;i<1000;++i) assert(requestStart()==proto::ACK_OK);
  saved();
  assert(SD.attempts==writes);
  assert(requestStart(hikeId,0,0)==proto::ACK_OK);
  assert(sentAnchors==2 && storage::pointCount()==3 && readAt(2).startAnchor);
  assert(!readAt(2).lat7 && !readAt(2).lon7 && !readAt(2).src);

  oldStart(altitude);
  P.lastPointTime=N.now;
  assert(storage::appendImmediatePoint(point(5),{}));
  assert(requestStart(hikeId,150000000,-120000000)==proto::ACK_OK);
  assert(storage::pointCount()==3 && sentAnchors==1 && readAt(2).startAnchor);
}

void manualStartSuite() {
  evidence();
  for(bool altitude:{false,true}) {
    preflight(altitude);
    faults(altitude);
    queueAndReplay(altitude);
  }
  printf("PASS manual start: PSRAM=%d, both track formats, 109 torn lengths, 2000 repetitions, SD and lifecycle guards\n",fakePsram);
}
}
