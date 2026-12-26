#include <unity.h>
#include "qmc5883p.h"

void setUp() {}
void tearDown() {}

namespace {
struct Bus {
  uint8_t regs[16]{};
  unsigned writes = 0, bursts = 0;
  bool fail = false, ignoreMode = false;
  Bus() { regs[0] = 0x80; }
  bool read(uint8_t reg, uint8_t* bytes, uint8_t size) {
    if (fail) return false;
    if (reg == 1 && size == 6) ++bursts;
    memcpy(bytes, regs + reg, size);
    return true;
  }
  bool write(uint8_t reg, uint8_t value) {
    ++writes;
    if (!(ignoreMode && reg == 0x0a)) regs[reg] = value;
    return true;
  }
};

void correct_identity_required_before_configuration() {
  Bus bus;
  bus.regs[0]=0x81;
  bus.regs[0x0a]=0x05;
  TEST_ASSERT_TRUE(qmc::start(bus) == qmc::Result::WrongId);
  TEST_ASSERT_FALSE(qmc::standby(bus));
  bus.fail = true;
  TEST_ASSERT_TRUE(qmc::start(bus) == qmc::Result::Io);
  TEST_ASSERT_EQUAL(0, bus.writes);
}

void config_readback_and_standby() {
  Bus bus;
  TEST_ASSERT_TRUE(qmc::start(bus) == qmc::Result::Ok);
  TEST_ASSERT_EQUAL_HEX8(0x0c, bus.regs[0x0b]);
  TEST_ASSERT_EQUAL_HEX8(0x05, bus.regs[0x0a]);
  TEST_ASSERT_TRUE(qmc::standby(bus));
  TEST_ASSERT_EQUAL_HEX8(0, bus.regs[0x0a]);
  bus.ignoreMode = true;
  TEST_ASSERT_TRUE(qmc::start(bus) == qmc::Result::Config);
}

void fresh_little_endian_samples_only() {
  Bus bus;
  float m[3];
  TEST_ASSERT_TRUE(qmc::read(bus,m) == qmc::Result::Waiting);
  TEST_ASSERT_EQUAL(0, bus.bursts);
  bus.regs[9]=3;
  TEST_ASSERT_TRUE(qmc::read(bus,m) == qmc::Result::Overflow);
  TEST_ASSERT_EQUAL(1, bus.bursts);
  bus.regs[9]=1;
  TEST_ASSERT_TRUE(qmc::read(bus,m) == qmc::Result::Invalid);
  const uint8_t sample[] = {0x01,0x80,0x34,0x12,0xfe,0xff};
  memcpy(bus.regs+1,sample,6);
  TEST_ASSERT_TRUE(qmc::read(bus,m) == qmc::Result::Overflow);
  bus.regs[2]=0xff;
  TEST_ASSERT_TRUE(qmc::read(bus,m) == qmc::Result::Ok);
  TEST_ASSERT_EQUAL(-255, int(m[0]));
  TEST_ASSERT_EQUAL(0x1234, int(m[1]));
  TEST_ASSERT_EQUAL(-2, int(m[2]));
  bus.fail=true;
  TEST_ASSERT_TRUE(qmc::read(bus,m) == qmc::Result::Io);
}

const float flat[3] = {0,0,1}, side[3] = {1,0,0}, north[3] = {3000,0,6000};
const compass::Calibration empty{};
void turns(qmc::Session& s, uint32_t start, bool rotate=true, float radius=6700) {
  s.begin(qmc::Mode::Calibration, start);
  for (unsigned i=1;i<=500;++i) {
    float m[3]{}, g[3]{};
    const int axis=i%3;
    const int sign=i%6 < 3 ? 1 : -1;
    m[axis]=sign*radius;
    g[axis]=sign;
    s.add(start + 40*i, m, rotate ? g : flat, empty, 0, false);
  }
}
void settle(qmc::Session& s,uint32_t t, const float* g=flat) {
  for (unsigned i=1;i<=12;++i) s.add(t+40*i,north,g,empty,0,false);
}
compass::Calibration example() {
  qmc::Session s;
  turns(s,0); settle(s,20000);
  compass::Calibration cal;
  TEST_ASSERT_TRUE(s.candidate(20480,cal)==qmc::Check::Ready);
  return cal;
}

void successful_turns_and_quarter_turn() {
  const auto cal=example();
  TEST_ASSERT_TRUE(compass::valid(cal));
  qmc::Session s;
  s.begin(qmc::Mode::Preview,0);
  s.add(100,north,flat,cal,0,false);
  TEST_ASSERT_FLOAT_WITHIN(0.1,0,s.angle(100));
  const float east[3]={0,3000,6000};
  s.add(200,east,flat,cal,0,false);
  TEST_ASSERT_FLOAT_WITHIN(0.1,90,s.angle(200));
  TEST_ASSERT_TRUE(isnan(s.angle(500)));
  s.add(600,east,flat,cal,0,true);
  TEST_ASSERT_FLOAT_WITHIN(0.1,270,s.angle(600));
  s.add(640,east,side,cal,0,false);
  TEST_ASSERT_TRUE(isnan(s.angle(640)));
  s.add(680,east,nullptr,cal,0,false);
  TEST_ASSERT_TRUE(isnan(s.angle(680)));
  s.add(720,east,flat,cal,0,false);
  s.invalidate();
  TEST_ASSERT_TRUE(isnan(s.angle(720)));
  TEST_ASSERT_TRUE(s.expired(20000));
}

void rejects_early_flat_tilt_stale_and_distorted_field() {
  qmc::Session s;
  auto cal=example();
  const float original=cal.field;
  s.begin(qmc::Mode::Calibration,0);
  TEST_ASSERT_TRUE(s.candidate(19999,cal)==qmc::Check::More);
  TEST_ASSERT_TRUE(s.candidate(20100,cal)==qmc::Check::More);
  turns(s,0,false); settle(s,20000);
  TEST_ASSERT_EQUAL(4,s.axes());
  TEST_ASSERT_TRUE(s.candidate(20480,cal)==qmc::Check::Rotate);
  turns(s,0); settle(s,20000,side);
  TEST_ASSERT_TRUE(s.candidate(20480,cal)==qmc::Check::Level);
  settle(s,20480);
  TEST_ASSERT_TRUE(s.candidate(21400,cal)==qmc::Check::Stale);
  turns(s,0,true,19000); settle(s,20000);
  TEST_ASSERT_TRUE(s.candidate(20480,cal)==qmc::Check::Field);
  TEST_ASSERT_EQUAL_FLOAT(original,cal.field);
}

void cancel_timeout_and_millis_wrap() {
  qmc::Session s;
  const uint32_t start = UINT32_MAX - 15000;
  turns(s,start); settle(s,start+20000);
  compass::Calibration cal;
  TEST_ASSERT_TRUE(s.candidate(start+20480,cal)==qmc::Check::Ready);
  TEST_ASSERT_TRUE(s.stalled(start+21980));
  TEST_ASSERT_TRUE(s.expired(start+180000));
  TEST_ASSERT_TRUE(s.candidate(start+180000,cal)==qmc::Check::Timeout);
  s.stop();
  TEST_ASSERT_FALSE(s.active());
  TEST_ASSERT_TRUE(s.candidate(start+180000,cal)==qmc::Check::NotActive);
  s.begin(qmc::Mode::Calibration,1);
  TEST_ASSERT_EQUAL(0,s.samples());
  TEST_ASSERT_EQUAL(0,s.axes());
}

struct Store {
  compass::Calibration a{}, b{}, legacy{};
  bool corrupt = false, failCommit = false, failWrite = false;
  uint8_t active = 0;
  bool badSelector = false;
  uint8_t getUChar(const char*,uint8_t def) { return badSelector ? def : active; }
  size_t putUChar(const char*,uint8_t v) { if (failCommit) return 0; active=v; return 1; }
  bool isKey(const char* key) { return strcmp(key, "active") || active != 0; }
  size_t getBytesLength(const char*) { return sizeof(a); }
  compass::Calibration& slot(const char* k) {
    return !strcmp(k,"calA") ? a : !strcmp(k,"calB") ? b : legacy;
  }
  size_t putBytes(const char* k,const void* value,size_t n) {
    if (failWrite) return 0;
    memcpy(&slot(k),value,n);
    if (corrupt) slot(k).offset[1] += 1;
    return n;
  }
  size_t getBytes(const char* k,void* value,size_t n) { memcpy(value,&slot(k),n); return n; }
};

void failed_staging_keeps_active_calibration() {
  Store store;
  store.legacy=example();
  compass::Calibration cal;
  TEST_ASSERT_TRUE(qmc::load(store,cal));
  TEST_ASSERT_TRUE(qmc::save(store,cal));
  TEST_ASSERT_EQUAL(1,store.active);
  auto next=cal;
  next.offset[0]=123;
  store.corrupt=true;
  TEST_ASSERT_FALSE(qmc::save(store,next));
  store.corrupt=false;
  store.failWrite=true;
  TEST_ASSERT_FALSE(qmc::save(store,next));
  store.failWrite=false;
  store.failCommit=true;
  TEST_ASSERT_FALSE(qmc::save(store,next));
  TEST_ASSERT_EQUAL(1,store.active);
  TEST_ASSERT_TRUE(qmc::load(store,cal));
  TEST_ASSERT_EQUAL_FLOAT(0,cal.offset[0]);
  store.failCommit=false;
  TEST_ASSERT_TRUE(qmc::save(store,next));
  TEST_ASSERT_EQUAL(2,store.active);
  TEST_ASSERT_TRUE(qmc::load(store,cal));
  TEST_ASSERT_EQUAL_FLOAT(123,cal.offset[0]);
  TEST_ASSERT_FALSE(qmc::save(store,empty));
  TEST_ASSERT_EQUAL(2,store.active);
}

void unreadable_selector_does_not_overwrite_either_slot() {
  Store store;
  auto cal=example();
  TEST_ASSERT_TRUE(qmc::save(store,cal));
  store.badSelector=true;
  cal.offset[0]=500;
  TEST_ASSERT_FALSE(qmc::load(store,cal));
  TEST_ASSERT_FALSE(qmc::save(store,cal));
  TEST_ASSERT_EQUAL_FLOAT(0,store.a.offset[0]);
  TEST_ASSERT_EQUAL(0,store.b.magic);
  TEST_ASSERT_EQUAL(1,store.active);
}
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(correct_identity_required_before_configuration);
  RUN_TEST(config_readback_and_standby);
  RUN_TEST(fresh_little_endian_samples_only);
  RUN_TEST(successful_turns_and_quarter_turn);
  RUN_TEST(rejects_early_flat_tilt_stale_and_distorted_field);
  RUN_TEST(cancel_timeout_and_millis_wrap);
  RUN_TEST(failed_staging_keeps_active_calibration);
  RUN_TEST(unreadable_selector_does_not_overwrite_either_slot);
  return UNITY_END();
}
