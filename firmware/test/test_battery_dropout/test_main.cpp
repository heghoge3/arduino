#include <unity.h>
#include <initializer_list>
#include <cstring>
#include "../../src/sensors.h"
#include "logic.h"
#include "proto.h"

namespace {
sensors::Power missing() {
  sensors::Power p{false,NAN,NAN,0,false};
  battery::Level level;
  p.estimatePercent(level,1,180);
  return p;
}

void cold_boot_while_ina_is_missing_does_not_invent_an_alert() {
  const auto absent=missing();
  TEST_ASSERT_FALSE(absent.batteryKnown());
  TEST_ASSERT_EQUAL_UINT16(0,absent.reportedMv());
  logic::PowerLogic power;
  TEST_ASSERT_EQUAL(logic::CAMP,power.update(1,absent.controlPercent(),0));
  TEST_ASSERT_EQUAL(logic::MOVING,power.update(2,absent.controlPercent(),10));
  TEST_ASSERT_FALSE(power.low());
  TEST_ASSERT_FALSE(power.critical());
  TEST_ASSERT_TRUE(power.gpsContinuous(logic::GPS_ALWAYS));
}

void missing_samples_cannot_release_power_saving_or_repeat_an_acked_alarm() {
  const auto absent=missing();
  for (uint8_t pct : {4,12,70}) {
    logic::PowerLogic power;
    logic::Alerts alerts;
    power.update(1,pct,0);
    const auto flags=[&]() {
      return (power.low() ? proto::AL_LOW_BATT : 0) |
             (power.critical() ? proto::AL_CRIT_BATT : 0);
    };
    const uint8_t expected=flags();
    alerts.update(1,expected);
    alerts.ack(expected);
    for (uint32_t t=2;t<=3600;++t) {
      power.update(t,absent.controlPercent(),t);
      TEST_ASSERT_EQUAL_UINT8(expected,flags());
      TEST_ASSERT_FALSE(alerts.update(t,flags()).openWindow);
      TEST_ASSERT_TRUE(!alerts.unacked());
      if (t==900) {
        logic::PowerLogic wake;
        std::memcpy(&wake,&power,sizeof(power));
        power=wake;
      }
    }
    TEST_ASSERT_TRUE(power.moving());
    TEST_ASSERT_EQUAL(pct==4?300:pct==12?60:10,power.logIntervalS());
    TEST_ASSERT_EQUAL(pct==4?0:pct==12?120:30,power.beaconIntervalS(30));
    TEST_ASSERT_EQUAL(pct==70,power.gpsContinuous(logic::GPS_ALWAYS));
    TEST_ASSERT_EQUAL(pct!=70,power.gpsForScheduledLog());
    power.update(3900,absent.controlPercent(),3600);
    TEST_ASSERT_FALSE(power.moving());
    TEST_ASSERT_EQUAL_UINT8(expected,flags());
    power.update(3901,pct,3600);
    TEST_ASSERT_FALSE(alerts.update(3901,flags()).openWindow);
  }
}

void only_a_successful_measurement_releases_the_existing_hysteresis() {
  const auto absent=missing();
  logic::PowerLogic power;
  TEST_ASSERT_EQUAL(logic::CRITICAL,power.update(1,4,0));
  TEST_ASSERT_EQUAL(logic::CRITICAL,power.update(2,absent.controlPercent(),0));
  TEST_ASSERT_EQUAL(logic::CRITICAL,power.update(3,8,0));
  TEST_ASSERT_EQUAL(logic::ECONOMY,power.update(4,9,0));
  TEST_ASSERT_EQUAL(logic::ECONOMY,power.update(5,absent.controlPercent(),0));
  TEST_ASSERT_EQUAL(logic::ECONOMY,power.update(6,18,0));
  TEST_ASSERT_EQUAL(logic::CAMP,power.update(7,19,0));
  TEST_ASSERT_EQUAL(logic::CRITICAL,power.update(8,0,0));
  // An actually measured floating input on ESP USB is different from an I2C failure.
  sensors::Power usb{true,1.66f,0,0,false};
  usb.checkUsbInput(true);
  TEST_ASSERT_EQUAL(logic::CAMP,power.update(9,usb.controlPercent(),0));
}
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(cold_boot_while_ina_is_missing_does_not_invent_an_alert);
  RUN_TEST(missing_samples_cannot_release_power_saving_or_repeat_an_acked_alarm);
  RUN_TEST(only_a_successful_measurement_releases_the_existing_hysteresis);
  return UNITY_END();
}
