#include <unity.h>
#include "battery_time.h"
#include <cstring>

void setUp() {}
void tearDown() {}

void estimates() {
  struct Example { float hours; const char* text; };
  const Example tests[]={
    {NAN,"-- ч"}, {INFINITY,"-- ч"}, {-1,"-- ч"}, {0,"Заряд!"},
    {.015625f,"<1 мин"}, {1.f/60,"~1 мин"}, {20.f/60,"~20 мин"},
    {.5f,"~30 мин"}, {.99f,"~59 мин"}, {.999f,"~1 ч"},
    {1,"~1 ч"}, {1.5f,"~2 ч"}, {23.4f,"~23 ч"}, {23.9f,"~1 д"},
    {24,"~1 д"}, {24.5f,"~1д 1ч"}, {47.4f,"~1д 23ч"}, {48,"~2 д"},
    {4500.f/17.6f,"~10д 16ч"}, {6553.5f,"~273д 2ч"}, {6554,"-- ч"},
  };
  for (auto e:tests) {
    char text[36]{};
    battery::timeLabel(text,sizeof(text),e.hours);
    TEST_ASSERT_EQUAL_STRING(e.text,text);
  }
}

void all_ble_estimates_fit_the_lcd_field() {
  for (int n=1;n<=65535;++n) {
    char text[36]{};
    battery::timeLabel(text,sizeof(text),n/10.f);
    TEST_ASSERT_EQUAL_CHAR('~',text[0]);
    TEST_ASSERT_TRUE(text[1]!='0');
    unsigned count=0;
    for (auto p=text; *p; ++p) if ((*p & 0xc0)!=0x80) ++count;
    TEST_ASSERT_TRUE(count<=9);
    TEST_ASSERT_TRUE(std::strlen(text)<sizeof(text)-1);
  }
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(estimates);
  RUN_TEST(all_ble_estimates_fit_the_lcd_field);
  return UNITY_END();
}
