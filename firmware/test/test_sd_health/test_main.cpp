#include <unity.h>
#include "../../src/sd_health.h"
namespace {
bool mounted,available,readFailed;
unsigned reads;
uint32_t space;
}
namespace storage {
bool sdOk() { return mounted; }
bool capacityReadFailed() { return readFailed; }
bool readCapacityMb(uint32_t& total,uint32_t& result) {
  total=15116;
  ++reads;
  readFailed=!available;
  if (!available) return false;
  result=space;
  return true;
}
}
void setUp() { readFailed=false; mounted=available=true; reads=0; space=300; }
void tearDown() {}
namespace {
void no_hidden_reads() {
  storage::SdHealth h;
  uint32_t out=123;
  for (int i=0;i<1000;++i) h.check(false,false,&out);
  TEST_ASSERT_EQUAL_UINT(0,reads);
  TEST_ASSERT_EQUAL_UINT(123,out);
}
void missing_or_failed_is_not_zero_capacity() {
  storage::SdHealth h;
  uint32_t out=123, total=999;
  mounted=false;
  TEST_ASSERT_EQUAL_UINT(9,h.check(true,false,&out).code);
  TEST_ASSERT_EQUAL_UINT(0,reads);
  mounted=true; available=false;
  TEST_ASSERT_EQUAL_UINT(9,h.check(true,false,&out,&total).code);
  TEST_ASSERT_EQUAL_UINT(0,total);
  TEST_ASSERT_EQUAL_UINT(0,out);
  TEST_ASSERT_EQUAL_UINT(1,reads);
  TEST_ASSERT_FALSE(h.ok(false));
  h.check(false,false,nullptr);
  TEST_ASSERT_FALSE(h.ok(false));
  available=true; space=0;
  TEST_ASSERT_EQUAL_UINT(10,h.check(true,false,&out).code);
  TEST_ASSERT_TRUE(h.ok(false));
  TEST_ASSERT_FALSE(h.ok(true));
}
void checked_once_and_consistent() {
  storage::SdHealth h;
  const uint32_t values[]={0,99,100,200,201,8000};
  const uint8_t expected[]={2,2,1,1,0,0};
  for (unsigned i=0;i<6;++i) {
    space=values[i];
    uint32_t out=123;
    uint32_t total=0;
    auto check=h.check(true,false,&out,&total);
    TEST_ASSERT_EQUAL_UINT(15116,total);
    TEST_ASSERT_EQUAL_UINT(6,check.id);
    TEST_ASSERT_EQUAL_UINT(i+1,reads);
    TEST_ASSERT_EQUAL_UINT(space,out);
    TEST_ASSERT_EQUAL_UINT(expected[i],check.level);
    TEST_ASSERT_EQUAL_UINT(expected[i] ? 10 : 0,check.code);
  }
  TEST_ASSERT_EQUAL_UINT(9,h.check(true,true,nullptr).code);
}
}
int main(int, char**) {
  UNITY_BEGIN();
  RUN_TEST(no_hidden_reads);
  RUN_TEST(missing_or_failed_is_not_zero_capacity);
  RUN_TEST(checked_once_and_consistent);
  return UNITY_END();
}
