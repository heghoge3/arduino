#include "sensors.h"
#include <cassert>
#include <cmath>
#include <cstdio>
#include <initializer_list>
using std::isnan;

// Both supported read paths expose the same BME values. The test only counts
// additional ESP and MPU conversions in the production readEnv function.
namespace bme280 {
struct Reading { float temperatureC, pressureHpa, humidity; };
}
namespace sensors {
constexpr float TEMP_SELF_HEAT_K = THERMAL_K;
float g_temperatureOffset, g_seaLevel = 1013.25f;
Presence g_pres{};
struct { bool simple; bool ready() const { return simple; } } g_accel72;
int bmeBus;
struct {
  float raw;
  bool takeForcedMeasurement() { return true; }
  float readTemperature() { return raw; }
  float readHumidity() { return 73; }
  float readPressure() { return 101325; }
  bool measure(int, uint8_t, bme280::Reading& out) {
    out = {raw, readPressure() / 100, readHumidity()};
    return true;
  }
} bme;
unsigned espReads, mpuReads;
float temperatureRead() { ++espReads; return 34; }
float mpuTemp() { ++mpuReads; return 30; }
#include "read-env.inc"
}  // namespace sensors

int main() {
  using namespace sensors;
  g_pres.bme = g_pres.bmeIdOk = g_pres.mpu = true;
  for (int i = 0; i < 3600; ++i) {
    const auto sample = readEnv();
    assert(sample.ok && sample.hum == 73 && sample.altBaro == 0);
  }
  std::printf("K=%.2f 3600 BME samples: ESP=%u MPU=%u\n", TEMP_SELF_HEAT_K,espReads,mpuReads);
  std::fflush(stdout);
  const bool active = TEMP_SELF_HEAT_K != 0;
  assert(espReads == (active ? 3600 : 0) && mpuReads == espReads);
  for (bool full : {false,true}) for (bool accelOnly : {false,true}) {
    g_pres.mpu = full;
    g_accel72.simple = accelOnly;
    for (float raw : {-20.f, 0.f, 12.5f, 35.f}) for (float offset : {0.f, -1.5f, 1.5f}) {
      bme.raw = raw;
      g_temperatureOffset = offset;
      espReads = mpuReads = 0;
      const auto sample = readEnv();
      const bool includeMpu = full && !accelOnly;
      const float inner = includeMpu ? 32 : 34;
      const float expected = raw - TEMP_SELF_HEAT_K * fmaxf(0,inner - raw) + offset;
      assert(sample.ok && sample.tempRaw == raw && fabsf(sample.tempCorr - expected) < 0.0001f);
      assert(espReads == unsigned(active) && mpuReads == unsigned(active && includeMpu));
    }
  }
  g_pres.bme = false;
  const auto absent = readEnv();
  assert(!absent.ok && isnan(absent.tempRaw) && isnan(absent.tempCorr));
}
