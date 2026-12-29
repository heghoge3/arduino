#include "fixture.h"
namespace {
void existing(bool altitude,unsigned length,bool mark) {
  setup(altitude);
  if (mark) {
    proto::Mark m{}; m.time=hikeId+1;
    assert(storage::appendMark(m)==marks::Status::Stored);
  } else {
    assert(storage::appendPoint(point(1),{}));
  }
  SD.data[mark?markFile:track].resize(length);
  storage::openHike(0);
  const auto original=SD.data;
  assert(!storage::prepareHike(hikeId));
  assert(!storage::hikeStart() && SD.data==original);
}
void missedCsv(bool altitude,bool mark) {
  setup(altitude);
  assert(storage::appendPoint(point(1),{}));
  proto::Mark m{}; m.time=hikeId+1;
  assert(storage::appendMark(m)==marks::Status::Stored);
  const auto original=SD.data;
  SD.missOnce=mark ? marksCsv : csv;
  storage::openHike(hikeId);
  assert(SD.missOnce.empty() && SD.data==original);
}
void interrupted(int fault) {
  setup(true);
  storage::openHike(0);
  SD.data.clear();
  if (fault==0) SD.shortCsv=1;
  if (fault==1) SD.loseWrite=true;
  if (fault==2) SD.shortWrite=2;
  if (fault==3) SD.partial=5;
  assert(!storage::prepareHike(hikeId));
  assert(!storage::hikeStart());
  const auto original=SD.data;
  if (fault==3) {
    assert(!storage::prepareHike(hikeId));
    assert(SD.data==original); // Never complete unrecognized bytes by guessing.
  } else {
    assert(storage::prepareHike(hikeId) && storage::verifyClosedCheckpoint());
  }
}
void retry(int fault) {
  setup(true);
  storage::openHike(0);
  SD.data.clear();
  assert(storage::prepareHike(hikeId));
  storage::openHike(0);
  const auto healthy=SD.data;
  if (fault==1) SD.data[csv].push_back('x');
  if (fault==2) SD.data[marksCsv].push_back('x');
  if (fault==3) SD.data[csv][0]^=1;
  if (fault==4) SD.data[marksCsv].pop_back();
  if (fault==5) SD.data[csv].clear();
  if (fault==6) SD.data[marksCsv].clear();
  if (fault==7) SD.shortRead=1;
  if (fault==8) SD.data.erase(track);
  if (fault==9) {
    char p[40];
    hikefiles::pathsForHike(hikeId,csv,p,marksCsv,markFile);
    SD.data[p].clear();
  }
  if (fault>=10) {
    const char* ext[]={"ack","end","evc","del","atp"};
    SD.data[String("/tracks/")+std::to_string(hikeId)+"."+ext[fault-10]]={1};
  }
  const auto original=SD.data;
  if (!fault || fault==5 || fault==6) {
    assert(storage::prepareHike(hikeId));
    assert(storage::verifyClosedCheckpoint());
    assert(storage::altitudeTrack() && SD.data==healthy);
  } else {
    assert(!storage::prepareHike(hikeId));
    assert(!storage::hikeStart() && SD.data==original);
  }
}
}
int main() {
  for(bool altitude : {false,true}) {
    missedCsv(altitude,false);
    missedCsv(altitude,true);
    const size_t width=altitude?proto::POINT_ALT_SIZE:proto::POINT_SIZE;
    for(unsigned n=1;n<=width;n++) existing(altitude,n,false);
    for(unsigned n=1;n<=marks::RECORD;n++) existing(altitude,n,true);
  }
  for(int fault=0;fault<15;fault++) retry(fault);
  for(int fault=0;fault<4;fault++) interrupted(fault);
  puts("PASS: START refuses orphan data, 294 cases including empty retries");
}
