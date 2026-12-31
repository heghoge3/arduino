#include <unity.h>
#include "start_guard.h"
using namespace startguard;
void setUp() {}
void tearDown() {}
namespace {
struct Store {
  uint8_t raw = 0;
  unsigned reads = 0, writes = 0;
  bool full = false, lost = false;
  uint8_t load() { ++reads; return raw; }
  bool save(uint8_t value) {
    ++writes;
    if (!full && !lost) raw = value;
    return !full;
  }
};
using Boot = Guard<Store>;
const Phase steps[] = {Phase::Prepare, Phase::Bus, Phase::Clock, Phase::Input, Phase::Output, Phase::Mount, Phase::Files, Phase::Track, Phase::Resume, Phase::Clear};
void rtc_trace_rejects_bad_words_and_invalid_stages() {
  Trace ram{};
  TEST_ASSERT_TRUE(ram.get()==Phase::Clear);
  const char* labels[]={"R1","R2","R3","R4","R5","R6","R7"};
  for(int n=0;n<256;n++) {
    auto phase=Phase(n);
    ram.mark(phase);
    if(n<0xa1 || n>0xa7) {
      TEST_ASSERT_TRUE(ram.get()==Phase::Clear);
      continue;
    }
    TEST_ASSERT_TRUE(decode(n)==Phase::Fault);
    TEST_ASSERT_EQUAL_STRING(labels[n-0xa1],label(phase));
    TEST_ASSERT_TRUE(ram.get()==phase);
    for(int i=0;i<32;i++) {
      Trace one{ram.tag^(1u<<i),ram.inverse};
      Trace two{ram.tag,ram.inverse^(1u<<i)};
      TEST_ASSERT_TRUE(one.get()==Phase::Clear);
      TEST_ASSERT_TRUE(two.get()==Phase::Clear);
    }
    ram.mark(Phase::Clear);
    TEST_ASSERT_TRUE(ram.get()==Phase::Clear);
  }
}
void cuts_after_each_step() {
  for (int cut=1; cut<=9; ++cut) {
    Store s;
    Boot boot(s);
    TEST_ASSERT_TRUE(boot.inspect(true)==Phase::Clear);
    for (int i=0;i<cut;++i) TEST_ASSERT_TRUE(boot.enter(steps[i]));
    for (int i=0;i<5000;++i) {
      Boot reboot(s);
      TEST_ASSERT_TRUE(reboot.inspect(true)==steps[cut-1]);
      TEST_ASSERT_FALSE(reboot.enter(Phase::Bus));
    }
    TEST_ASSERT_EQUAL_UINT(cut,s.writes);
    Boot retry(s);
    retry.inspect(true);
    TEST_ASSERT_TRUE(retry.release());
    TEST_ASSERT_FALSE(retry.release());
    Boot fresh(s);
    TEST_ASSERT_TRUE(fresh.inspect(true)==Phase::Clear);
  }
}
void good_start_and_wakes() {
  Store s;
  Boot boot(s);
  boot.inspect(true);
  for (auto next:steps) TEST_ASSERT_TRUE(boot.enter(next));
  TEST_ASSERT_EQUAL_UINT(10,s.writes);
  TEST_ASSERT_EQUAL_UINT(0,s.raw);
  unsigned reads=s.reads;
  for (unsigned i=0;i<2000;++i) {
    Boot wake(s);
    TEST_ASSERT_TRUE(wake.inspect(false)==Phase::Clear);
    for (auto next:steps) TEST_ASSERT_TRUE(wake.enter(next));
  }
  TEST_ASSERT_EQUAL_UINT(reads,s.reads);
  TEST_ASSERT_EQUAL_UINT(10,s.writes);
}
void optional_track_and_unambiguous_labels() {
  Store s;
  Boot boot(s);
  boot.inspect(true);
  for (auto next:steps) if (next!=Phase::Track) TEST_ASSERT_TRUE(boot.enter(next));
  TEST_ASSERT_EQUAL_UINT(9,s.writes);
  TEST_ASSERT_EQUAL_UINT(0,s.raw);
  const char* names[]={"P0","01","S1","S2","S3","02","03","04","05","00"};
  for(int i=0;i<10;++i) TEST_ASSERT_EQUAL_STRING(names[i],label(steps[i]));
  TEST_ASSERT_EQUAL_STRING("NVS",label(Phase::Fault));
}
void aborted_or_out_of_order_spi_route() {
  Store s;
  Boot boot(s);
  boot.inspect(true);
  for (auto next:steps) if (next!=Phase::Clock && next!=Phase::Input && next!=Phase::Output)
      TEST_ASSERT_TRUE(boot.enter(next));
  TEST_ASSERT_EQUAL_UINT(7,s.writes);
  TEST_ASSERT_EQUAL_UINT(0,s.raw);
  for(int n=2;n<=4;++n) {
    Store st;
    Boot missing(st);
    missing.inspect(true);
    for(int i=0;i<n;++i) TEST_ASSERT_TRUE(missing.enter(steps[i]));
    TEST_ASSERT_TRUE(missing.routing());
    TEST_ASSERT_FALSE(missing.enter(steps[n==4 ? 2 : n+1]));
    TEST_ASSERT_FALSE(missing.routing());
  }
}
void rejects_invalid_and_changed_record() {
  for (int i=1;i<256;++i) {
    Store s;
    s.raw=i;
    Boot boot(s);
    TEST_ASSERT_TRUE(boot.inspect(true)!=Phase::Clear);
    s.raw=uint8_t(i+1);
    TEST_ASSERT_FALSE(boot.release());
    TEST_ASSERT_EQUAL_UINT(0,s.writes);
  }
}
void fails_closed_on_io_and_order() {
  for (int cut=0;cut<10;++cut) for(int lost=0;lost<=1;++lost) {
    Store s;
    Boot boot(s);
    boot.inspect(true);
    for(int i=0;i<cut;++i) TEST_ASSERT_TRUE(boot.enter(steps[i]));
    s.full=!lost; s.lost=lost;
    TEST_ASSERT_FALSE(boot.enter(steps[cut]));
    TEST_ASSERT_FALSE(boot.release());
    TEST_ASSERT_FALSE(boot.enter(Phase::Bus));
  }
  Store s;
  Boot boot(s);
  boot.inspect(true);
  TEST_ASSERT_FALSE(boot.enter(Phase::Mount));
  TEST_ASSERT_EQUAL_UINT(0,s.writes);
}
void retry_needs_fresh_hold_and_release() {
  uint32_t start=0xffffff00;
  Retry r(start);
  auto poll=[&](uint32_t t,bool b,bool a=false,bool on=true){
    return r.update(start+t,on,a,b);
  };
  TEST_ASSERT_FALSE(poll(0,true));
  TEST_ASSERT_FALSE(poll(2500,true));
  TEST_ASSERT_FALSE(poll(2550,false));
  TEST_ASSERT_FALSE(poll(2650,false));
  TEST_ASSERT_FALSE(poll(2700,true));
  TEST_ASSERT_FALSE(poll(4699,false));
  TEST_ASSERT_FALSE(poll(4700,true));
  TEST_ASSERT_FALSE(poll(6800,true,true));
  TEST_ASSERT_FALSE(poll(7000,false));
  TEST_ASSERT_FALSE(poll(7100,true));
  TEST_ASSERT_FALSE(poll(9100,true));
  TEST_ASSERT_FALSE(poll(9150,false,false,false));
  TEST_ASSERT_FALSE(poll(9300,false));
  TEST_ASSERT_FALSE(poll(9400,true));
  TEST_ASSERT_FALSE(poll(11400,true));
  TEST_ASSERT_FALSE(poll(11500,false));
  TEST_ASSERT_FALSE(poll(11590,true));
  TEST_ASSERT_FALSE(poll(11600,false));
  TEST_ASSERT_TRUE(poll(11700,false));
  TEST_ASSERT_FALSE(poll(12000,false));
}
void detail_press_needs_release_and_must_not_share_retry() {
  for (int i=0;i<512;i++) {
    const uint32_t t=i==0 ? 0u : UINT32_MAX-uint32_t(i);
    InfoKey key(t);
    TEST_ASSERT_FALSE(key.update(t+100,true,false));
    TEST_ASSERT_FALSE(key.update(t+200,false,false));
    TEST_ASSERT_FALSE(key.update(t+220,true,false));
    TEST_ASSERT_FALSE(key.update(t+279,true,false));
    TEST_ASSERT_TRUE(key.update(t+280,true,false));
    TEST_ASSERT_FALSE(key.update(t+4000,true,false));
    TEST_ASSERT_FALSE(key.update(t+4100,false,false));
    TEST_ASSERT_FALSE(key.update(t+4110,true,false));
    TEST_ASSERT_FALSE(key.update(t+4200,true,true));
    TEST_ASSERT_FALSE(key.update(t+4400,true,false));
    TEST_ASSERT_FALSE(key.update(t+4500,false,false));
    TEST_ASSERT_FALSE(key.update(t+4600,true,false));
    TEST_ASSERT_TRUE(key.update(t+4660,true,false));
  }
}
}
int main(int, char**) {
  UNITY_BEGIN();
  RUN_TEST(rtc_trace_rejects_bad_words_and_invalid_stages);
  RUN_TEST(cuts_after_each_step);
  RUN_TEST(optional_track_and_unambiguous_labels);
  RUN_TEST(good_start_and_wakes);
  RUN_TEST(aborted_or_out_of_order_spi_route);
  RUN_TEST(rejects_invalid_and_changed_record);
  RUN_TEST(fails_closed_on_io_and_order);
  RUN_TEST(retry_needs_fresh_hold_and_release);
  RUN_TEST(detail_press_needs_release_and_must_not_share_retry);
  return UNITY_END();
}
