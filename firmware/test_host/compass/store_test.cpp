#include "fixture.h"

namespace {
void initial(unsigned slot) {
  compassusb::stop();
  flash={};
  auto c=example(1500);
  flash.putBytes("cal",&c,sizeof(c));
  if (slot) {
    c.offset[0]=1000;
    flash.putBytes(slot==1 ? "calA":"calB",&c,sizeof(c));
    flash.putUChar("active",slot);
  }
  flash.restart();
}
float loadedBias() {
  const uint8_t slot=flash.getUChar("active",0);
  compass::Calibration c;
  const char* key=slot==1 ? "calA":slot==2 ? "calB":"cal";
  assert(flash.getBytes(key,&c,sizeof(c))==sizeof(c) && compass::valid(c));
  return c.offset[0];
}
void unreadableSelector() {
  initial(1);
  const auto original=flash.data.at("calA").bytes;
  flash.denyRead="active";
  boot();
  // Must not silently fall back to the stale legacy value.
  assert(compassusb::checkCode()==3);
  flash.restart();
  boot();
  calibrate(123);
  flash.denyRead="active";
  flash.denyWrite="active";
  const bool saved=saveCalibration();
  const bool intact=original==flash.data.at("calA").bytes;
  printf("unreadable selector: saved=%d writes=%zu active preserved=%d\n", saved,flash.writes.size(),intact);
  assert(!saved && flash.writes.empty() && intact);
  flash.restart();
  flash.available=false;
  assert(!saveCalibration() && flash.writes.empty());
  flash.restart();
  for (unsigned invalid:{0,3,255,256}) {
    if (invalid<=255) flash.putUChar("active",invalid);
    else flash.putUShort("active",1);
    flash.restart();
    assert(!saveCalibration() && flash.writes.empty());
  }
}
void interrupt(unsigned slot,unsigned operation,TypedStore::Fault fail) {
  initial(slot);
  const auto active=slot==1 ? "calA":slot==2 ? "calB":"cal";
  const auto original=flash.data.at(active).bytes;
  boot();
  calibrate(123);
  flash.hit=operation;
  flash.fault=fail;
  bool saved=false,cut=false;
  try { saved=saveCalibration(); }
  catch (TypedStore::Cut&) { cut=true; }
  assert(cut==(fail==TypedStore::PowerLoss));
  assert(!saved && flash.data.at(active).bytes==original);
  assert(flash.writes.size()==operation);
  const bool switched=operation==2 &&
      (fail==TypedStore::LostAck || fail==TypedStore::Unreadable || fail==TypedStore::PowerLoss);
  flash.restart();
  const auto expect=switched ? 123.0f : slot ? 1000.0f:1500.0f;
  assert(loadedBias()==expect);
  compassusb::stop();
  boot();
  compassusb::openPage(false);
  Wire.field(3000,3000,5200);
  sample();
  const float angle=atan2f(3000,3000-expect)*180/M_PI;
  assert(fabsf(compassusb::heading()-angle)<0.01f);
  compassusb::closePage();
  calibrate(123);
  assert(saveCalibration() && loadedBias()==123);
  assert(flash.writes.size()==(switched ? 0u:2u));
  assert(flash.data.at(active).bytes==original);
}
}
int main() {
  unreadableSelector();
  for (unsigned current:{0,1,2}) {
    for (unsigned operation:{1,2}) {
      for (auto fault:{TypedStore::Refuse,TypedStore::LostAck,TypedStore::NoChange,
                      TypedStore::Unreadable,TypedStore::PowerLoss})
        interrupt(current,operation,fault);
    }
  }
  flash.restart();
  for (int n=0;n<100;++n) { calibrate(123); assert(saveCalibration()); }
  assert(flash.writes.empty());
  puts("PASS compass store: legacy + A/B, 30 interruptions, selector errors, 100 repeats without a write");
}
