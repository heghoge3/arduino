#include "sensors.h"
#include "logic.h"
#include "radio.h"
#include "gps_override.h"
#include <assert.h>
#include <math.h>
#include <stdio.h>

int main() {
  for (unsigned flags=0; flags<4; ++flags) {
    const auto timing=radio::connectionTiming(flags&1, flags&2);
    const uint16_t lo=flags ? 12 : 320, hi=flags ? 24 : 400;
    const uint16_t latency=flags ? 0 : 4, timeout=flags ? 400 : 600;
    assert(timing.matches(lo,latency,timeout));
    assert(timing.matches(hi,latency,timeout));
    assert(!timing.matches(lo-1,latency,timeout));
    assert(!timing.matches(hi+1,latency,timeout));
    assert(!timing.matches(lo,latency+1,timeout));
    assert(!timing.matches(hi,latency,timeout-1));
  }
  puts("PASS: live, status-only and quiet sessions use the negotiated BLE timing limits");
  GpsOverride gps;
  assert(!gps.wanted(false, false, 0));
  gps.set(true, 100);
  assert(gps.wanted(false, false, 101));  // на стоянке не выключается следующим тиком
  assert(!gps.wanted(false, true, 102));  // защита аккумулятора важнее консоли
  assert(gps.wanted(true, true, 103));    // автоматический поиск точки при критическом заряде
  assert(!gps.wanted(false, false, 600100));
  gps.set(false, 700000);
  assert(!gps.wanted(true, false, 700001));
  assert(!gps.wanted(true, true, 700001));
  gps.clear();
  assert(gps.wanted(true, false, 700002));
  gps.set(true, UINT32_MAX - 100);
  assert(gps.wanted(false, false, 100));
  assert(!gps.wanted(false, false, 600000));
  puts("PASS: manual GPS survives camp policy, expires across millis wrap and respects critical battery");
  sensors::Power p{true, 0.0f, 0.0f, 0, false};
  logic::PowerLogic policy;
  assert(!p.batteryKnown());
  assert(policy.update(1, p.controlPercent(), 0) == logic::CAMP);
  assert(policy.update(2, p.controlPercent(), 12) == logic::MOVING);
  assert(policy.gpsContinuous(logic::GPS_ALWAYS));
  assert(!policy.low());
  puts("PASS: zero battery input does not disable movement/GPS or trigger battery alerts");

  p.voltage = 1.66f;
  p.checkUsbInput(true);
  assert(p.usbUncertain && !p.batteryKnown() && p.reportedMv() == 0);
  assert(policy.update(3, p.controlPercent(), 12) == logic::MOVING);
  p.checkUsbInput(false);
  assert(p.batteryKnown() && p.reportedMv() == 1660);
  assert(policy.update(4, p.controlPercent(), 12) == logic::CRITICAL);
  p.currentMa = 4.0f;
  p.checkUsbInput(true);
  assert(!p.usbUncertain && p.batteryKnown());
  p.currentMa = -5.0f;
  p.checkUsbInput(true);
  assert(p.batteryKnown());
  p.currentMa = 0;
  p.voltage = 2.0f;
  p.checkUsbInput(true);
  assert(p.batteryKnown() && p.reportedMv() == 2000);
  puts("PASS: floating input requires USB host, sub-2V and near-zero current");

  p.voltage = 3.3f;
  p.checkUsbInput(true);
  assert(p.batteryKnown());
  assert(policy.update(5, p.controlPercent(), 12) == logic::CRITICAL);
  assert(!policy.gpsContinuous(logic::GPS_ALWAYS));
  puts("PASS: a real depleted battery still triggers protection");

  p.voltage = NAN;
  assert(!p.batteryKnown());
  assert(policy.update(6, p.controlPercent(), 12) == logic::MOVING);
  p.voltage = 4.0f;
  p.ok = false;
  assert(!p.batteryKnown());
  puts("PASS: unavailable measurements are not treated as low charge");
}
