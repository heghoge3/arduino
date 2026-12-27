#include <unity.h>
#include "mpu_accel.h"
#include <initializer_list>

struct Bus {
  bool ack=true;
  int id[3]={-1,-1,-1};
  unsigned probes=0, reads=0, waits=0;
  bool wrong=false;
  void wait() { ++waits; }
  bool probe(uint8_t address) {
    wrong |= address!=0x69;
    ++probes;
    return ack;
  }
  bool read(uint8_t address, uint8_t reg, bool stop, uint8_t& value) {
    wrong |= address!=0x69 || reg!=0x75 || stop!=(reads==2);
    int answer=id[reads++];
    if (answer<0) return false;
    value=answer;
    return true;
  }
};
void setUp(){} void tearDown(){}
void normal_mpu_never_touches_the_clock() {
  Bus b; b.id[0]=0x68;
  TEST_ASSERT_TRUE(mpu::identify(b).recognized());
  TEST_ASSERT_EQUAL_UINT(1,b.probes);
  TEST_ASSERT_FALSE(b.wrong);
}
void retry_after_transient_or_stop_needed() {
  Bus b; b.id[2]=0x69;
  TEST_ASSERT_TRUE(mpu::identify(b).recognized());
  TEST_ASSERT_EQUAL_UINT(2,b.waits);
  TEST_ASSERT_FALSE(b.wrong);
}
void nack_and_failed_read_are_distinct() {
  Bus b; b.ack=false;
  TEST_ASSERT_FALSE(mpu::identify(b).ack);
  TEST_ASSERT_EQUAL_UINT(0,b.reads);
  Bus c;
  const auto id=mpu::identify(c);
  TEST_ASSERT_TRUE(id.ack);
  TEST_ASSERT_FALSE(id.read);
  TEST_ASSERT_FALSE(id.recognized());
}
void unsupported_identity_is_reported_but_never_accepted() {
  Bus b; b.id[1]=0x70;
  const auto id=mpu::identify(b);
  TEST_ASSERT_TRUE(id.read);
  TEST_ASSERT_EQUAL_HEX8(0x70,id.who);
  TEST_ASSERT_FALSE(id.recognized());
  TEST_ASSERT_FALSE(b.wrong);
}
struct Module {
  uint8_t power = 0x40, standby = 0, config = 0, who = 0x72;
  unsigned writes = 0, reads = 0, samples = 0, waited = 0;
  bool ignoreWake = false, ioError = false, frozen = false;
  int16_t z = 16384;
  bool reg(uint8_t r, uint8_t& out) {
    ++reads;
    switch (r) {
      case 0x6b: out=power; break;
      case 0x6c: out=standby; break;
      case 0x1c: out=config; break;
      case 0x75: out=who; break;
      default: TEST_FAIL_MESSAGE("unexpected register"); return false;
    }
    return true;
  }
  bool setPower(uint8_t v) { ++writes; if (!ignoreWake) power = v; return true; }
  void waitMs(unsigned ms) { waited += ms; }
  bool axes(mpu::Axes& a) {
    ++samples;
    a = {int16_t(frozen ? 0 : samples), 0, z};
    return !ioError;
  }
};
mpu::Identity id72() {
  Bus b;
  for (int& i : b.id) i=0x72;
  const auto id = mpu::identify(b);
  TEST_ASSERT_TRUE(id.candidate72());
  TEST_ASSERT_FALSE(id.recognized());
  TEST_ASSERT_FALSE(b.wrong);
  return id;
}
void no_register_access_if_who_is_mixed_or_unreadable() {
  for (int first : {-1, 0, 0x70, 0x68}) {
    Bus probe;
    probe.id[0]=first;
    probe.id[1]=probe.id[2]=0x72;
    Module mod;
    mpu::Accel72 driver;
    TEST_ASSERT_FALSE(driver.begin(mod, mpu::identify(probe)));
    TEST_ASSERT_EQUAL(0, mod.writes);
    TEST_ASSERT_EQUAL(0, mod.reads);
  }
}
void candidate_requires_plausible_registers_before_wake() {
  for (int error : {0,1,2,3,4}) {
    Module mod;
    if (error==0) mod.power=0xff;
    if (error==1) mod.power=0x20;
    if (error==2) mod.config=0xe0;
    if (error==3) mod.standby=0x38;
    if (error==4) mod.power=0x47;
    mpu::Accel72 driver;
    TEST_ASSERT_FALSE(driver.begin(mod, id72()));
    TEST_ASSERT_EQUAL_STRING("MAP", driver.result());
    TEST_ASSERT_EQUAL(0, mod.writes);
  }
}
void candidate_checks_gravity_and_restores_only_original_power() {
  for (int range : {0,1,2,3}) {
    mpu::Accel72 driver;
    Module mod;
    mod.config=range<<3;
    mod.z=-(16384>>range);
    mod.power=0x41;
    TEST_ASSERT_TRUE(driver.begin(mod, id72()));
    TEST_ASSERT_TRUE(driver.ready());
    TEST_ASSERT_EQUAL(1, mod.power);
    TEST_ASSERT_EQUAL(1, mod.writes);
    TEST_ASSERT_EQUAL(6, driver.plausible());
    TEST_ASSERT_EQUAL(16384>>range, int(driver.scale()));
    driver.stop(mod);
    TEST_ASSERT_FALSE(driver.ready());
    TEST_ASSERT_EQUAL(0x41, mod.power);
    TEST_ASSERT_EQUAL(2, mod.writes);
  }
}
void already_awake_candidate_requires_no_write() {
  mpu::Accel72 driver;
  Module mod;
  mod.power=0;
  TEST_ASSERT_TRUE(driver.begin(mod, id72()));
  driver.stop(mod);
  TEST_ASSERT_EQUAL(0, mod.writes);
}
void invalid_sample_or_ignored_wake_never_enables_driver() {
  for (int fault : {0,1,2,3,4}) {
    mpu::Accel72 driver;
    Module mod;
    if (fault==0) mod.ioError=true;
    if (fault==1) mod.z=0;
    if (fault==2) mod.z=32767;
    if (fault==3) mod.frozen=true;
    if (fault==4) mod.ignoreWake=true;
    TEST_ASSERT_FALSE(driver.begin(mod, id72()));
    TEST_ASSERT_FALSE(driver.ready());
    TEST_ASSERT_EQUAL(0x40, mod.power);
    const char* expected[]={"READ_AXES","GRAVITY","GRAVITY","FROZEN","READBACK"};
    TEST_ASSERT_EQUAL_STRING(expected[fault],driver.result());
  }
}
void identity_change_prevents_further_writes() {
  mpu::Accel72 driver;
  Module mod;
  mod.who=0x70;
  TEST_ASSERT_FALSE(driver.begin(mod, id72()));
  TEST_ASSERT_EQUAL(1, mod.writes);
  TEST_ASSERT_EQUAL(0, mod.samples);
  TEST_ASSERT_EQUAL_STRING("RESTORE",driver.result());
}
void inconsistent_72_then_standard_does_not_enable_either_driver() {
  Bus b;
  b.id[0]=0x72; b.id[1]=b.id[2]=0x68;
  const auto id=mpu::identify(b);
  TEST_ASSERT_FALSE(id.recognized());
  TEST_ASSERT_FALSE(id.candidate72());
}
void recheck_works_in_motion_and_disables_on_read_failure() {
  mpu::Accel72 driver;
  Module mod;
  TEST_ASSERT_TRUE(driver.begin(mod, id72()));
  TEST_ASSERT_TRUE(driver.needsPolling(true, false));
  TEST_ASSERT_FALSE(driver.needsPolling(false, false));
  TEST_ASSERT_FALSE(driver.needsPolling(true, true));
  mod.z=30000;
  TEST_ASSERT_TRUE(driver.recheck(mod));
  TEST_ASSERT_EQUAL(30000, driver.lastSample().z);
  mod.ioError=true;
  TEST_ASSERT_FALSE(driver.recheck(mod));
  TEST_ASSERT_FALSE(driver.ready());
  TEST_ASSERT_FALSE(driver.needsPolling(true, false));
  TEST_ASSERT_EQUAL_STRING("RECHECK",driver.result());
  TEST_ASSERT_EQUAL(0x40,mod.power);
}
void radio_wake_retains_verified_scale_and_original_power() {
  mpu::Accel72 before;
  Module mod;
  TEST_ASSERT_TRUE(before.begin(mod,id72()));
  const unsigned samples = mod.samples;
  mpu::Accel72 retained = before;
  mod.z = 30000; // already moving when the CPU comes back
  TEST_ASSERT_TRUE(retained.recheck(mod));
  TEST_ASSERT_EQUAL(samples+1,mod.samples);
  TEST_ASSERT_EQUAL(1,mod.writes);
  TEST_ASSERT_EQUAL_FLOAT(16384,retained.scale());
  retained.stop(mod);
  TEST_ASSERT_EQUAL(0x40,mod.power);
}
int main(){
  UNITY_BEGIN();
  RUN_TEST(normal_mpu_never_touches_the_clock);
  RUN_TEST(retry_after_transient_or_stop_needed);
  RUN_TEST(nack_and_failed_read_are_distinct);
  RUN_TEST(unsupported_identity_is_reported_but_never_accepted);
  RUN_TEST(no_register_access_if_who_is_mixed_or_unreadable);
  RUN_TEST(candidate_requires_plausible_registers_before_wake);
  RUN_TEST(candidate_checks_gravity_and_restores_only_original_power);
  RUN_TEST(already_awake_candidate_requires_no_write);
  RUN_TEST(invalid_sample_or_ignored_wake_never_enables_driver);
  RUN_TEST(identity_change_prevents_further_writes);
  RUN_TEST(inconsistent_72_then_standard_does_not_enable_either_driver);
  RUN_TEST(recheck_works_in_motion_and_disables_on_read_failure);
  RUN_TEST(radio_wake_retains_verified_scale_and_original_power);
  return UNITY_END();
}
