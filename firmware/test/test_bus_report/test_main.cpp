#include <initializer_list>
#include <unity.h>
#include <string.h>
#include "bus_report.h"
#include "logbuf.h"
void setUp() {}
void tearDown() {}
namespace {
void the_old_line_lost_the_lcd() {
  const char* old="I2C: BME280 да, INA219 да, MPU6050 ускорение 0x72, компас да, экран программный без ACK";
  logbuf::Ring ring{};
  ring.init();
  ring.push(0,0,logbuf::INFO,logbuf::M_SENS,old,strlen(old));
  TEST_ASSERT_EQUAL_STRING("I2C: BME280 да, INA219 да, MPU6050 ускорение 0x72, компас д",ring.pendingAt(0).text);
}
void keep_the_mode_distinct_from_a_successful_probe() {
  TEST_ASSERT_EQUAL_STRING("?",busreport::lcd(false,false,0x3e));
  TEST_ASSERT_EQUAL_STRING("?",busreport::lcd(true,false,0));
  TEST_ASSERT_EQUAL_STRING("?",busreport::lcd(true,false,0x7f));
  TEST_ASSERT_EQUAL_STRING("0x3E",busreport::lcd(true,false,0x3e));
  TEST_ASSERT_EQUAL_STRING("0x3F",busreport::lcd(true,false,0x3f));
  TEST_ASSERT_EQUAL_STRING("без ACK",busreport::lcd(true,true,0x3e));
  TEST_ASSERT_EQUAL_STRING("?",busreport::lcd(false,true,0));
}
void keep_every_field_through_daily_and_binary_logs() {
  for (const auto* panel : {"0x3E","0x3F","без ACK","?"}) {
    for (unsigned n=0;n<256;++n) {
      busreport::Line msg;
      msg.format(panel,n&1,n&2,n&4,n&8,n&16,n&32,n&64,n&128);
      TEST_ASSERT_TRUE(strlen(msg.text)<=proto::MAX_LOG_TEXT);
      TEST_ASSERT_NOT_NULL(strstr(msg.text,panel));
      if (n&3) {
        TEST_ASSERT_NOT_NULL(strstr(msg.text,(n&1)?"SENS=пауза":"SENS=тест"));
        TEST_ASSERT_NULL(strstr(msg.text,"BME280="));
      } else {
        TEST_ASSERT_NOT_NULL(strstr(msg.text,(n&128)?"QMC=да":"QMC=нет"));
        TEST_ASSERT_NOT_NULL(strstr(msg.text,(n&4)?((n&8)?"BME280=да":"BME280=ID?"):"BME280=нет"));
        TEST_ASSERT_NOT_NULL(strstr(msg.text,(n&16)?"INA219=да":"INA219=нет"));
        TEST_ASSERT_NOT_NULL(strstr(msg.text,(n&32)?"MPU6050=0x72":((n&64)?"MPU6050=да":"MPU6050=нет")));
      }
      logbuf::Ring ring{};
      ring.init();
      ring.push(1798598347,100,logbuf::INFO,logbuf::M_SENS,msg.text,strlen(msg.text));
      char text[160]{};
      logbuf::formatLine(ring.pendingAt(0),text,sizeof(text));
      TEST_ASSERT_NOT_NULL(strstr(text,msg.text));
      uint8_t bytes[99]{};
      auto size=proto::encodeLog(ring.pendingAt(0),bytes,sizeof(bytes));
      proto::LogLine row{};
      TEST_ASSERT_TRUE(proto::decodeLog(bytes,size,row));
      TEST_ASSERT_EQUAL_STRING(msg.text,row.text);
    }
  }
}
}
int main(int,char**) {
  UNITY_BEGIN();
  RUN_TEST(the_old_line_lost_the_lcd);
  RUN_TEST(keep_the_mode_distinct_from_a_successful_probe);
  RUN_TEST(keep_every_field_through_daily_and_binary_logs);
  return UNITY_END();
}
