#include <unity.h>
#include <cstring>
#include <initializer_list>
#include <map>
#include <string>
#include "motion_probe.h"

using namespace motionprobe;
void setUp() {}
void tearDown() {}

namespace {
constexpr mpu::Axes Flat={0,0,16384}, Side={16384,0,0};

// Emulate a latched interrupt. The *electrical* level changes polarity
// between DATA_RDY and WOM. Reading INT_STATUS releases the line.
struct Device {
  uint8_t regs[128]={}, initial[128]={};
  mpu::Axes xyz=Flat;
  bool asserted=false;
  int nack=-1, ignored=-1, unreadable=-1;
  unsigned writes=0, writes20=0;
  bool drdyConnected=true;
  Device() {
    regs[0x75]=0x72;
    regs[0x1f]=7;
    regs[0x6b]=1;
    std::memcpy(initial,regs,sizeof(regs));
  }
  void wait() {}
  bool probe(uint8_t addr) { return addr==0x69; }
  bool read(uint8_t addr,uint8_t r,bool,uint8_t& out) {
    return probe(addr) && reg(r,out);
  }
  bool reg(uint8_t r,uint8_t& out) {
    if (r>=sizeof(regs) || r==unreadable) return false;
    out=regs[r];
    if (r==Status) event(false,false);
    return true;
  }
  bool set(uint8_t r,uint8_t v) {
    if (r>=sizeof(regs)) return false;
    ++writes;
    if (r==0x20) ++writes20;
    if (r!=ignored) regs[r]=v;
    if (r!=nack) return true;
    nack=-1; // Even a write with lost ACK can have reached the chip.
    return false;
  }
  bool high() const { return (regs[0x37]&0x80) ? !asserted : asserted; }
  void event(bool flag=true,bool pin=true) {
    regs[Status]=flag ? Mot : 0;
    asserted=pin;
  }
  bool axes(mpu::Axes& a) { a=xyz; return true; }
};

struct Store {
  std::map<std::string,uint32_t> data;
  unsigned writes=0;
  bool drop=false;
  uint32_t getUInt(const char* key,uint32_t fallback) {
    auto entry=data.find(key);
    return entry==data.end() ? fallback : entry->second;
  }
  size_t putUInt(const char* key,uint32_t value) {
    ++writes;
    if (!drop) data[key]=value;
    return sizeof(value);
  }
};

struct Fixture {
  Trial t{};
  Device bus;
  uint32_t now=0;
  Fixture() { t.beginWom(now,16384); }
  void tick() {
    if (bus.regs[0x38]==DataReady) {
      bus.regs[Status]=DataReady;
      bus.asserted=bus.drdyConnected;
    }
    now+=40;
    t.tick(bus,now);
  }
  void until(Stage target) {
    for (int i=0;i<1000 && t.stage!=target && t.active() && !t.sleeping();++i) tick();
    TEST_ASSERT_EQUAL(target,t.stage);
  }
  void tilt(bool flag=true,bool pin=true) {
    until(Stage::Tilt);
    bus.xyz=Side;
    bus.event(flag,pin);
  }
  void replace() {
    tilt();
    until(Stage::Replace);
    bus.xyz=Flat;
    bus.event(); // Motion on return must not count as a wake.
    until(Stage::Countdown);
  }
  void sleep() {
    replace();
    const auto start=now;
    until(Stage::Sleep);
    TEST_ASSERT_TRUE(now-start>=3500);
    TEST_ASSERT_TRUE(bus.high());
    TEST_ASSERT_EQUAL_UINT8(0,bus.regs[Status]);
    t.sleepAt=12000000;
  }
  void wake(Wake cause=Wake::External,bool flag=true,bool pin=true,uint64_t us=3000000) {
    bus.event(flag,pin);
    Trial retained=t;
    retained.wake(bus,cause,retained.sleepAt+us);
    t=retained;
  }
  void restored(Result expected) {
    TEST_ASSERT_EQUAL(Stage::Done,t.stage);
    TEST_ASSERT_EQUAL(expected,t.result);
    TEST_ASSERT_EQUAL_UINT32(0,t.dirty);
    TEST_ASSERT_EQUAL_UINT32(0,bus.writes20);
    for (int r=0;r<128;++r)
      if (r!=Status) TEST_ASSERT_EQUAL_HEX8(bus.initial[r],bus.regs[r]);
  }
};

void data_ready_is_high_then_wom_is_latched_low() {
  Fixture f;
  TEST_ASSERT_TRUE(f.t.wom);
  f.until(Stage::Ready);
  TEST_ASSERT_EQUAL_HEX8(0x20,f.bus.regs[0x37]);
  TEST_ASSERT_EQUAL_HEX8(DataReady,f.bus.regs[0x38]);
  f.until(Stage::Drain);
  TEST_ASSERT_EQUAL_UINT8(3,f.t.readyMatches);
  TEST_ASSERT_FALSE(f.bus.high());
  f.until(Stage::Tilt);
  TEST_ASSERT_TRUE(f.t.readyConfirmed());
  TEST_ASSERT_EQUAL_HEX8(0x07,f.bus.regs[0x6c]);
  TEST_ASSERT_EQUAL_HEX8(0x28,f.bus.regs[0x6b]);
  TEST_ASSERT_EQUAL_HEX8(0x01,f.bus.regs[0x1d]);
  TEST_ASSERT_EQUAL_HEX8(0x07,f.bus.regs[0x1e]);
  TEST_ASSERT_EQUAL_HEX8(0x26,f.bus.regs[0x1f]);
  TEST_ASSERT_EQUAL_HEX8(0xc0,f.bus.regs[0x69]);
  TEST_ASSERT_EQUAL_HEX8(0xa0,f.bus.regs[0x37]);
  TEST_ASSERT_EQUAL_HEX8(0x40,f.bus.regs[0x38]);
  TEST_ASSERT_TRUE(f.bus.high());
  f.bus.event();
  TEST_ASSERT_FALSE(f.bus.high());
  f.tick();
  TEST_ASSERT_TRUE(f.bus.high());
  f.t.finish(f.bus,Result::Cancel);
  f.restored(Result::Cancel);
}

void low_ext0_after_real_tilt_restores_and_persists_separately() {
  Fixture f;
  f.sleep();
  Store s;
  s.data["mot72-v1"]=History::encode(3);
  History history{};
  history.load(s);
  TEST_ASSERT_FALSE(history.womConfirmed);
  TEST_ASSERT_FALSE(history.remember(s,f.t));
  f.wake();
  f.restored(Result::Pass);
  TEST_ASSERT_TRUE(history.remember(s,f.t));
  TEST_ASSERT_TRUE(history.remember(s,f.t));
  TEST_ASSERT_EQUAL_UINT32(1,s.writes);
  TEST_ASSERT_EQUAL_UINT32(2,s.data.size());
  History loaded{};
  loaded.load(s);
  TEST_ASSERT_TRUE(loaded.womConfirmed);
  TEST_ASSERT_EQUAL_UINT8(3,loaded.confirmed);
  s.data["mot72-wom-v1"]^=1;
  loaded.load(s);
  TEST_ASSERT_FALSE(loaded.womConfirmed);
  TEST_ASSERT_EQUAL_UINT8(3,loaded.confirmed);
  Store dropped;
  dropped.drop=true;
  History fresh{};
  TEST_ASSERT_FALSE(fresh.remember(dropped,f.t));
  TEST_ASSERT_FALSE(fresh.womConfirmed);
}

void motion_flag_and_low_pin_must_coincide() {
  Fixture missing;
  missing.bus.drdyConnected=false;
  missing.until(Stage::Done);
  missing.restored(Result::NoPin);
  TEST_ASSERT_EQUAL_UINT8(3,missing.t.readyFlags);
  TEST_ASSERT_EQUAL_UINT8(0,missing.t.readyPins);
  Fixture split;
  split.tilt(true,false);
  split.tick();
  split.bus.event(false,true);
  split.until(Stage::Done);
  split.restored(Result::NoPin);
  for (int bits=0;bits<3;++bits) {
    Fixture f;
    f.tilt(bits&1,bits&2);
    f.until(Stage::Done);
    f.restored((bits&1) ? Result::NoPin : Result::NoMotion);
  }
}

void quiet_period_or_countdown_interrupt_is_a_false_alarm() {
  for (Stage stage : {Stage::Quiet,Stage::Countdown}) {
    Fixture f;
    if (stage==Stage::Countdown) f.replace();
    else f.until(stage);
    f.bus.event();
    f.tick();
    f.restored(Result::FalseAlarm);
  }
}

void timer_button_early_or_missing_evidence_never_qualifies() {
  struct Case { Wake cause; bool flag,pin; uint64_t us; Result result; };
  const Case cases[]={
    {Wake::Timer,true,true,12000000,Result::Timer},
    {Wake::Other,true,true,3000000,Result::Cancel},
    {Wake::External,true,true,200000,Result::Early},
    {Wake::External,false,true,3000000,Result::Unconfirmed},
    {Wake::External,true,false,3000000,Result::Unconfirmed}
  };
  for (const auto& c: cases) {
    Fixture f;
    f.sleep();
    f.wake(c.cause,c.flag,c.pin,c.us);
    f.restored(c.result);
    Store s;
    History h{};
    TEST_ASSERT_FALSE(h.remember(s,f.t));
    TEST_ASSERT_EQUAL_UINT32(0,s.writes);
  }
}

void missing_ack_at_each_new_register_rolls_back() {
  for (int r : {0x6b,0x6c,0x1d,0x1e,0x1f,0x69,0x37,0x38}) {
    Fixture f;
    f.until(Stage::Drain);
    f.bus.nack=r;
    f.until(Stage::Done);
    f.restored(Result::Io);
    TEST_ASSERT_EQUAL_HEX8(r,f.t.failure.reg);
    TEST_ASSERT_EQUAL(Fault::Write,f.t.failure.fault);
  }
}

void readback_and_wake_read_errors_are_reported() {
  Fixture f;
  f.bus.ignored=0x69;
  f.until(Stage::Done);
  f.restored(Result::Io);
  TEST_ASSERT_EQUAL_HEX8(0x69,f.t.failure.reg);
  TEST_ASSERT_EQUAL(Fault::Different,f.t.failure.fault);
  Fixture g;
  g.sleep();
  g.bus.unreadable=Status;
  g.wake();
  g.restored(Result::Io);
  TEST_ASSERT_EQUAL(Step::Wake,g.t.failure.step);
}

void failed_restoration_disqualifies_a_real_wake() {
  Fixture f;
  f.sleep();
  f.bus.ignored=0x69;
  f.wake();
  TEST_ASSERT_EQUAL(Result::Restore,f.t.result);
  TEST_ASSERT_TRUE(f.t.dirty!=0);
  TEST_ASSERT_EQUAL_HEX8(0x69,f.t.restoreFailure.reg);
  TEST_ASSERT_EQUAL_HEX8(0,f.bus.regs[0x38]);
  TEST_ASSERT_EQUAL_HEX8(1,f.bus.regs[0x6b]);
  Store s;
  History h{};
  TEST_ASSERT_FALSE(h.remember(s,f.t));
  TEST_ASSERT_EQUAL_UINT32(0,s.writes);
}

void wrong_identity_or_unsafe_map_refuses_all_writes() {
  for (int r : {0x1c,0x1d,0x1e,0x23,0x37,0x38,0x69,0x6a,0x6b,0x6c}) {
    Fixture unsafe;
    unsafe.bus.regs[r]=0x80;
    unsafe.until(Stage::Done);
    TEST_ASSERT_EQUAL(Result::Map,unsafe.t.result);
    TEST_ASSERT_EQUAL_HEX8(r,unsafe.t.failure.reg);
    TEST_ASSERT_EQUAL_UINT32(0,unsafe.bus.writes);
  }
  Fixture f;
  f.bus.regs[0x75]=0x68;
  f.until(Stage::Done);
  TEST_ASSERT_EQUAL(Result::Sensor,f.t.result);
  TEST_ASSERT_EQUAL_UINT32(0,f.bus.writes);
}
} // namespace

int main() {
  UNITY_BEGIN();
  RUN_TEST(data_ready_is_high_then_wom_is_latched_low);
  RUN_TEST(low_ext0_after_real_tilt_restores_and_persists_separately);
  RUN_TEST(motion_flag_and_low_pin_must_coincide);
  RUN_TEST(quiet_period_or_countdown_interrupt_is_a_false_alarm);
  RUN_TEST(timer_button_early_or_missing_evidence_never_qualifies);
  RUN_TEST(missing_ack_at_each_new_register_rolls_back);
  RUN_TEST(readback_and_wake_read_errors_are_reported);
  RUN_TEST(failed_restoration_disqualifies_a_real_wake);
  RUN_TEST(wrong_identity_or_unsafe_map_refuses_all_writes);
  return UNITY_END();
}
