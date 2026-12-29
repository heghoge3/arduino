#include <unity.h>
#include <cstring>
#include "proto.h"

namespace {
void require_explicit_request() {
  proto::Command command{};
  uint8_t bytes[]={proto::VERSION,proto::CMD_GET_INFO,0,0};
  TEST_ASSERT_EQUAL_UINT8(proto::ACK_OK,proto::decodeCommand(bytes,2,command));
  TEST_ASSERT_EQUAL_UINT8(0,command.flag);
  for(unsigned flag=0;flag!=256;++flag) {
    bytes[2]=flag;
    TEST_ASSERT_EQUAL_UINT8(flag==1 ? proto::ACK_OK:proto::ACK_BAD_ARGS,
        proto::decodeCommand(bytes,3,command));
    TEST_ASSERT_EQUAL_UINT8(proto::ACK_BAD_ARGS,proto::decodeCommand(bytes,4,command));
  }
  bytes[2]=1;
  TEST_ASSERT_EQUAL_UINT8(proto::ACK_OK,proto::decodeCommand(bytes,3,command));
  TEST_ASSERT_EQUAL_UINT8(1,command.flag);
}

void legacy_and_extended_layout() {
  for (uint8_t checks=0;checks<=proto::MAX_CHECKS;++checks) {
    proto::Info m{};
    m.nChecks=checks;
    m.gnssMask=proto::INFO_ALTITUDE_TRACK|proto::INFO_DEVICE_OPTIONS|3;
    m.tempOffset100=-350;
    m.strideCm=109;
    m.logMovingS=17;
    m.logCampS=129;
    m.headingOffset10=-900;
    m.compassInverted=true;
    m.debug=false;
    uint8_t plain[128]{},withPdr[128]{},full[128]{};
    size_t n=proto::encodeInfo(m,plain,sizeof(plain));
    TEST_ASSERT_EQUAL_UINT32(29+4*checks,n);
    TEST_ASSERT_EQUAL_HEX8(0xc3,plain[18]);
    m.hasSettings=true;
    TEST_ASSERT_EQUAL_UINT32(n+4,proto::encodeInfo(m,withPdr,sizeof(withPdr)));
    TEST_ASSERT_EQUAL_UINT8_ARRAY(plain,withPdr,n);
    m.hasSettings=false;
    m.hasOptions=true;
    TEST_ASSERT_EQUAL_UINT32(n+11,proto::encodeInfo(m,full,sizeof(full)));
    TEST_ASSERT_EQUAL_UINT8_ARRAY(withPdr,full,n+4);
    const uint8_t tail[]={0xa2,0xfe,109,0,17,0,129,0,0x7c,0xfc,2};
    TEST_ASSERT_EQUAL_UINT8_ARRAY(tail,full+n,sizeof(tail));
    for (size_t cap=0;cap<n+11;++cap)
      TEST_ASSERT_EQUAL_UINT32(0,proto::encodeInfo(m,full,cap));
    m.hasSettings=true;
    m.debug=true;
    m.compassInverted=false;
    TEST_ASSERT_EQUAL_UINT32(n+11,proto::encodeInfo(m,full,n+11));
    TEST_ASSERT_EQUAL_HEX8(1,full[n+10]);
    TEST_ASSERT_TRUE(n+11<=proto::INFO_OPTIONS_MAX);
  }
  TEST_ASSERT_EQUAL_UINT32(88,proto::INFO_OPTIONS_MAX);
}
} // namespace

int main() {
  UNITY_BEGIN();
  RUN_TEST(require_explicit_request);
  RUN_TEST(legacy_and_extended_layout);
  return UNITY_END();
}
