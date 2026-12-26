#include <unity.h>
#include "mpu_identity.h"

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
int main(){
  UNITY_BEGIN();
  RUN_TEST(normal_mpu_never_touches_the_clock);
  RUN_TEST(retry_after_transient_or_stop_needed);
  RUN_TEST(nack_and_failed_read_are_distinct);
  RUN_TEST(unsupported_identity_is_reported_but_never_accepted);
  return UNITY_END();
}
