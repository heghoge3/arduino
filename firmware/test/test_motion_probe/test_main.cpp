#include <unity.h>
#include <initializer_list>
#include "motion_probe.h"
#include "hike_menu.h"

using namespace motionprobe;
void setUp() {}
void tearDown() {}

namespace {
constexpr mpu::Axes Flat={0,0,16384}, Side={16384,0,0};

// INT is latched, and reading INT_STATUS clears both the flag and the pin.
// They can also be raised independently to model a missing wire or noise.
struct Device {
  uint8_t regs[128]={};
  mpu::Axes xyz=Flat;
  bool pin=false, axesOk=true;
  unsigned ids=0, writes=0;
  int wrongIdAt=-1, nackAt=-1, ignoredAt=-1, unreadable=-1;
  uint8_t order[24]={};
  Device() {
    regs[0x75]=0x72;
    regs[0x1f]=7;
    regs[0x20]=11;
  }
  void wait() {}
  bool probe(uint8_t address) { return address==0x69; }
  bool read(uint8_t address,uint8_t r,bool,uint8_t& out) {
    if (address!=0x69 || r!=0x75) return false;
    out=int(++ids)==wrongIdAt ? 0x70 : regs[r];
    return true;
  }
  bool reg(uint8_t r,uint8_t& out) {
    if (r==unreadable || r>=sizeof(regs)) return false;
    out=regs[r];
    if (r==Status) event(false,false);
    return true;
  }
  bool set(uint8_t r,uint8_t value) {
    if (r>=sizeof(regs) || writes>=sizeof(order)) return false;
    order[writes++]=r;
    if (int(writes)!=ignoredAt) regs[r]=value;
    // A missing ACK need not mean the register was left untouched.
    return int(writes)!=nackAt;
  }
  bool high() const { return pin; }
  void event(bool flag=true,bool high=true) { regs[Status]=flag ? Mot : 0; pin=high; }
  bool axes(mpu::Axes& a) { a=xyz; return axesOk; }
};

struct Fixture {
  Device bus;
  Trial t{};
  uint32_t now;
  explicit Fixture(uint32_t start=0) : now(start) { t.begin(now,16384); }
  void advance() { now+=40; t.tick(bus,now); }
  void until(Stage stage) {
    for (int i=0;i<1100 && t.stage!=stage && t.active() && !t.sleeping();++i) advance();
    TEST_ASSERT_EQUAL(stage,t.stage);
  }
  void tilt(bool flag=true,bool pin=true) {
    until(Stage::Tilt);
    bus.xyz=Side;
    bus.event(flag,pin);
  }
  void sleep() {
    tilt();
    until(Stage::Replace);
    bus.xyz=Flat;
    bus.event();  // placing it down can itself cause another interrupt
    until(Stage::Sleep);
    t.sleepAt=12000000;
  }
  void restored(Result expected) {
    TEST_ASSERT_EQUAL(Stage::Done,t.stage);
    TEST_ASSERT_EQUAL(expected,t.result);
    TEST_ASSERT_FALSE(t.active());
    TEST_ASSERT_EQUAL_UINT8(0,t.dirty);
    TEST_ASSERT_EQUAL_UINT8(0,bus.regs[0x1c]);
    TEST_ASSERT_EQUAL_UINT8(7,bus.regs[0x1f]);
    TEST_ASSERT_EQUAL_UINT8(11,bus.regs[0x20]);
    TEST_ASSERT_EQUAL_UINT8(0,bus.regs[0x37]);
    TEST_ASSERT_EQUAL_UINT8(0,bus.regs[0x38]);
  }
};

void requires_three_matching_reads_before_any_write() {
  for (int index : {1,2,3}) {
    Fixture f;
    f.bus.wrongIdAt=index;
    f.until(Stage::Done);
    TEST_ASSERT_EQUAL(Result::Sensor,f.t.result);
    TEST_ASSERT_EQUAL_UINT(0,f.bus.writes);
  }
}

void refuses_conflicting_or_unsupported_configuration() {
  for (uint8_t r : {0x1c,0x37,0x38,0x6b,0x6c}) {
    Fixture f;
    f.bus.regs[r]=0x80;
    f.until(Stage::Done);
    TEST_ASSERT_EQUAL(Result::Map,f.t.result);
    TEST_ASSERT_EQUAL_UINT(0,f.bus.writes);
  }
  Fixture f;
  f.bus.pin=true;
  f.until(Stage::Done);
  TEST_ASSERT_EQUAL(Result::IdleHigh,f.t.result);
  TEST_ASSERT_EQUAL_UINT(0,f.bus.writes);
}

void write_failure_or_ignored_write_restores_every_touched_register() {
  for (int i=1;i<=Count;++i) {
    Fixture fail;
    fail.bus.nackAt=i;
    fail.until(Stage::Done);
    fail.restored(Result::Io);
    Fixture ignore;
    ignore.bus.ignoredAt=i;
    ignore.until(Stage::Done);
    ignore.restored(Result::Io);
  }
}

void failure_to_restore_is_visible_and_other_registers_are_recovered() {
  Fixture f;
  f.until(Stage::Warm);
  f.bus.ignoredAt=int(f.bus.writes)+1;
  f.t.finish(f.bus,Result::Cancel);
  TEST_ASSERT_EQUAL(Result::Restore,f.t.result);
  TEST_ASSERT_EQUAL_UINT8(Mot,f.bus.regs[0x38]);
  TEST_ASSERT_EQUAL_UINT8(0x10,f.t.dirty);
  TEST_ASSERT_EQUAL_UINT8(0,f.bus.regs[0x1c]);
  TEST_ASSERT_EQUAL_UINT8(0,f.bus.regs[0x37]);
  f.t.finish(f.bus,Result::Cancel);
  f.restored(Result::Cancel);
}

void identity_change_stops_even_restore_writes() {
  Fixture f;
  f.until(Stage::Quiet);
  const unsigned writes=f.bus.writes;
  f.bus.regs[0x75]=0x70;
  f.advance();
  TEST_ASSERT_EQUAL(Result::Restore,f.t.result);
  TEST_ASSERT_EQUAL_UINT(writes,f.bus.writes);
  TEST_ASSERT_NOT_EQUAL(0,f.t.dirty);
}

void sensor_or_status_read_error_never_qualifies_for_sleep() {
  Fixture f;
  f.until(Stage::Quiet);
  f.bus.unreadable=Status;
  f.advance();
  f.restored(Result::Io);
  Fixture g;
  g.tilt();
  g.bus.axesOk=false;
  g.advance();
  g.restored(Result::Io);
}

void rejects_noise_in_both_stationary_intervals() {
  for (Stage phase : {Stage::Quiet,Stage::Countdown}) {
    for (int source : {0,1,2}) {
      Fixture f;
      if (phase==Stage::Countdown) {
        f.tilt();
        f.until(Stage::Replace);
        f.bus.xyz=Flat;
      }
      f.until(phase);
      f.bus.event(source==0,source==1);
      if (source==2) f.bus.xyz=Side;
      f.advance();
      f.restored(Result::FalseAlarm);
    }
  }
}

void lack_of_stillness_or_tilt_times_out() {
  Fixture f;
  for (int i=0;i<310 && f.t.active();++i) {
    f.bus.xyz=(i%2) ? Side : Flat;
    f.advance();
  }
  f.restored(Result::Unstable);
  TEST_ASSERT_EQUAL_UINT(0,f.bus.writes);
  Fixture g;
  g.until(Stage::Tilt);
  g.until(Stage::Done);
  g.restored(Result::NoTilt);
}

void tilt_needs_both_latched_status_and_gpio() {
  Fixture f;
  f.tilt(true,false);
  f.until(Stage::Done);
  f.restored(Result::NoPin);
  TEST_ASSERT_TRUE(f.t.motion);
  TEST_ASSERT_FALSE(f.t.signal);
  for (bool pin : {false,true}) {
    Fixture g;
    g.tilt(false,pin);
    g.until(Stage::Done);
    g.restored(Result::NoMotion);
  }
}

void stale_interrupt_while_waiting_for_tilt_is_rejected() {
  for (int source : {0,1,2}) {
    Fixture f;
    f.until(Stage::Tilt);
    f.bus.event(source!=0,source!=1);
    f.advance();
    for (int i=0;i<12;++i) f.advance();
    TEST_ASSERT_EQUAL(Stage::Tilt,f.t.stage);
    f.bus.xyz=Side;   // first matching XYZ is 520 ms after the latched event
    f.advance();
    f.restored(Result::FalseAlarm);
  }
}

void brief_lead_or_lag_is_accepted_only_with_a_matching_pin_and_flag() {
  for (int lead : {-4,0,12}) { // interrupt 160 ms late, simultaneous or 480 ms early
    Fixture f;
    f.until(Stage::Tilt);
    for (int i=0;i<=12;++i) {
      if (i==(lead>0 ? lead : 0)) f.bus.xyz=Side;
      if (i==(lead<0 ? -lead : 0)) f.bus.event();
      f.advance();
      if (f.t.stage==Stage::Replace) break;
    }
    f.until(Stage::Replace);
    f.t.finish(f.bus,Result::Cancel);
    f.restored(Result::Cancel);
  }
  for (bool pinFirst : {true,false}) {
    Fixture f;
    f.tilt(!pinFirst,pinFirst);
    f.advance();
    f.bus.event(pinFirst,!pinFirst);
    f.until(Stage::Done);
    f.restored(Result::NoPin);
  }
}

void impossible_rtc_timestamps_do_not_prove_a_wake() {
  for (int mode : {0,1,2,3}) {
    Fixture f;
    f.sleep();
    f.bus.event();
    uint64_t when=f.t.sleepAt;
    if (mode==0) f.t.sleepAt=0;
    if (mode==1) --when;
    if (mode==2) when+=(SleepSeconds+3)*1000000ULL;
    f.t.wake(f.bus,Wake::External,when);
    f.restored(Result::Unconfirmed);
  }
}

void real_external_wake_samples_gpio_before_clearing_status_and_restores() {
  Fixture f(0xfffffc00u);  // cross millis() wrap during the first quiet period
  f.sleep();
  TEST_ASSERT_FALSE(f.bus.pin);
  TEST_ASSERT_TRUE(f.t.motion && f.t.signal);
  TEST_ASSERT_EQUAL(Mot,f.t.tiltStatus);
  Trial retained=f.t;
  f.bus.event();
  retained.wake(f.bus,Wake::External,retained.sleepAt+3000000);
  f.t=retained;
  f.restored(Result::Pass);
  TEST_ASSERT_TRUE(f.t.wakePin);
  TEST_ASSERT_EQUAL(Mot,f.t.wakeStatus);
  TEST_ASSERT_FALSE(f.bus.pin);
  const uint8_t expected[]={0x1c,0x1f,0x20,0x37,0x38,0x38,0x37,0x20,0x1f,0x1c};
  TEST_ASSERT_EQUAL_UINT(sizeof(expected),f.bus.writes);
  TEST_ASSERT_EQUAL_UINT8_ARRAY(expected,f.bus.order,sizeof(expected));
  f.t.wake(f.bus,Wake::Timer,f.t.sleepAt+12000000);
  f.restored(Result::Pass);  // result is consumed only once
}

void timer_or_button_is_not_proof_even_with_coincident_interrupt() {
  for (Wake cause : {Wake::Timer,Wake::Other}) {
    Fixture f;
    f.sleep();
    f.bus.event();
    f.t.wake(f.bus,cause,f.t.sleepAt+SleepSeconds*1000000ULL);
    f.restored(cause==Wake::Timer ? Result::Timer : Result::Cancel);
  }
}

void early_external_wake_or_missing_corroboration_cannot_pass() {
  for (unsigned elapsed : {100u,1000000u}) {
    Fixture f;
    f.sleep();
    f.bus.event();
    f.t.wake(f.bus,Wake::External,f.t.sleepAt+elapsed);
    f.restored(Result::Early);
  }
  for (int source : {0,1,2}) {
    Fixture f;
    f.sleep();
    f.bus.event(source==0,source==1);
    f.t.wake(f.bus,Wake::External,f.t.sleepAt+3000000);
    f.restored(Result::Unconfirmed);
  }
}

void holding_on_side_does_not_send_device_to_sleep() {
  Fixture f;
  f.tilt();
  f.until(Stage::Replace);
  for (int i=0;i<170;++i) f.advance();
  TEST_ASSERT_EQUAL(Stage::Replace,f.t.stage);
  f.bus.xyz=Flat;
  f.until(Stage::Sleep);
  f.t.finish(f.bus,Result::Cancel);
  f.restored(Result::Cancel);
}

void explicit_menu_hold_required_for_motion_test() {
  using hike::Menu;
  using hike::Page;
  using K=Menu::Key;
  Menu m;
  m.input(K::A_SHORT,hike::IDLE);
  int i=0;
  while (i++<m.count(hike::IDLE) && m.item(m.selected,hike::IDLE)!=Page::Motion)
    m.input(K::B_SHORT,hike::IDLE);
  const auto slot=m.selected;
  TEST_ASSERT_EQUAL(K::NONE,m.input(K::A_SHORT,hike::IDLE));
  TEST_ASSERT_EQUAL(Page::Motion,m.page);
  TEST_ASSERT_EQUAL(K::NONE,m.input(K::B_SHORT,hike::IDLE));
  TEST_ASSERT_EQUAL(K::MOTION_TEST,m.input(K::B_LONG,hike::IDLE));
  TEST_ASSERT_EQUAL(Page::Motion,m.page);
  m.input(K::A_SHORT,hike::IDLE);
  TEST_ASSERT_EQUAL(Page::List,m.page);
  TEST_ASSERT_EQUAL(slot,m.selected);
}

void cancel_during_any_armed_stage_restores_configuration() {
  for (Stage phase : {Stage::Warm,Stage::Quiet,Stage::Tilt,Stage::Replace,Stage::Countdown,Stage::Sleep}) {
    Fixture f;
    if (phase==Stage::Replace || phase==Stage::Countdown || phase==Stage::Sleep) f.tilt();
    if (phase==Stage::Countdown || phase==Stage::Sleep) {
      f.until(Stage::Replace);
      f.bus.xyz=Flat;
    }
    f.until(phase);
    f.t.finish(f.bus,Result::Cancel);
    f.restored(Result::Cancel);
  }
}
} // namespace

int main() {
  UNITY_BEGIN();
  RUN_TEST(requires_three_matching_reads_before_any_write);
  RUN_TEST(refuses_conflicting_or_unsupported_configuration);
  RUN_TEST(write_failure_or_ignored_write_restores_every_touched_register);
  RUN_TEST(failure_to_restore_is_visible_and_other_registers_are_recovered);
  RUN_TEST(identity_change_stops_even_restore_writes);
  RUN_TEST(sensor_or_status_read_error_never_qualifies_for_sleep);
  RUN_TEST(rejects_noise_in_both_stationary_intervals);
  RUN_TEST(lack_of_stillness_or_tilt_times_out);
  RUN_TEST(tilt_needs_both_latched_status_and_gpio);
  RUN_TEST(stale_interrupt_while_waiting_for_tilt_is_rejected);
  RUN_TEST(brief_lead_or_lag_is_accepted_only_with_a_matching_pin_and_flag);
  RUN_TEST(impossible_rtc_timestamps_do_not_prove_a_wake);
  RUN_TEST(real_external_wake_samples_gpio_before_clearing_status_and_restores);
  RUN_TEST(timer_or_button_is_not_proof_even_with_coincident_interrupt);
  RUN_TEST(early_external_wake_or_missing_corroboration_cannot_pass);
  RUN_TEST(explicit_menu_hold_required_for_motion_test);
  RUN_TEST(holding_on_side_does_not_send_device_to_sleep);
  RUN_TEST(cancel_during_any_armed_stage_restores_configuration);
  return UNITY_END();
}
