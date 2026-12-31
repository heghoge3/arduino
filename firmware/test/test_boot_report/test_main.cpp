#include <unity.h>
#include <string.h>
#include "boot_report.h"
#include "logbuf.h"
void setUp() {}
void tearDown() {}
namespace {
void throughRing(const char* line) {
  TEST_ASSERT_TRUE(strlen(line)<=proto::MAX_LOG_TEXT);
  logbuf::Ring ring{};
  ring.init();
  ring.push(0,0,logbuf::INFO,logbuf::M_SYS,line,strlen(line));
  TEST_ASSERT_EQUAL_STRING(line,ring.pendingAt(0).text);
}
void exact_fields_survive() {
  bootreport::Lines msg;
  msg.format(4602,1,0,1,64);
  msg.summary(4547,0,0,2);
  TEST_ASSERT_EQUAL_STRING("включение #4602: питание [1] 0.1.64",msg.boot);
  TEST_ASSERT_EQUAL_STRING("пит 4547 сбой 0 WDT 0 спад U 2",msg.totals);
  throughRing(msg.boot);
  throughRing(msg.totals);
}
void all_codes_and_large_totals() {
  bootreport::Lines msg;
  for (int code=0;code<=255;++code) {
    msg.format(UINT32_MAX,code,255,255,255);
    throughRing(msg.boot);
  }
  msg.summary(UINT32_MAX,UINT32_MAX,uint64_t(UINT32_MAX)*3,UINT32_MAX);
  throughRing(msg.totals);
  TEST_ASSERT_NOT_NULL(strstr(msg.totals,"12884901885"));
  TEST_ASSERT_NOT_NULL(strstr(msg.totals,"спад U 4294967295"));
}
}
int main(int, char**) {
  UNITY_BEGIN();
  RUN_TEST(exact_fields_survive);
  RUN_TEST(all_codes_and_large_totals);
  return UNITY_END();
}
