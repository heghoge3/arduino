// Датчики на общей шине I²C: BME280, INA219, MPU6050, компас QMC5883P по запросу, LCD ST7567 (ACK или программная передача кадра).
// В сборке FAKE_SENSORS все значения эмулируются — для платы без датчиков.
#pragma once
#include <stdint.h>
#include <cmath>
#include "battery_forecast.h"
#include "mpu_accel.h"
#include "motion_probe.h"

namespace sensors {

struct Env {
  bool ok;
  float tempRaw;     // BME280 как есть (греется от электроники в корпусе)
  float tempCorr;    // с поправкой на перегрев
  float hum;
  float pressHpa;
  float altBaro;     // от давления на уровне моря (калибруется)
  float tempInternal;
};

struct Power {
  bool ok;
  float voltage;
  float currentMa;   // плюс — разряд
  uint8_t pct;
  bool usbUncertain;
  // An open input on the prototype floated around 1.5–1.7 V on ESP USB.
  // Keep the raw measurement, and do not infer battery presence or allow OTA.
  void checkUsbInput(bool usbHost) {
    usbUncertain = ok && usbHost && voltage >= 0.5f && voltage < 2.0f &&
                   currentMa >= -1.0f && currentMa <= 1.0f;
  }
  bool batteryKnown() const { return ok && !usbUncertain && voltage >= 0.5f && voltage <= 6.0f; }
  void estimatePercent(battery::Level& level, uint32_t nowS, uint32_t stepS) {
    // A floating sub-2 V input can precede USB detection on startup. Keep
    // the low-voltage response without remembering it as an empty pack.
    if (!batteryKnown() || voltage < 2.0f) {
      level.interrupt();
      pct = ok ? 0 : 100; // existing unknown-reading convention
      return;
    }
    pct = level.observe(battery::restPercent(voltage), nowS, stepS);
  }
  uint16_t reportedMv() const {
    return batteryKnown() ? uint16_t(voltage * 1000.0f + 0.5f) : 0;
  }
  // An I2C error provides no evidence that a depleted cell recovered.
  // Keep the existing service-USB behavior for a measured floating input.
  uint8_t controlPercent() const { return !ok ? 0xFF : batteryKnown() ? pct : 100; }
};

// A timer wake reads both sensors during setup. Only the immediately
// following tick may reuse that reading, while the load is unchanged.
// Retry suspect conversions immediately, just as on a normal boot.
inline bool reusableWakeSample(uint32_t nowMs, uint32_t startedMs, bool active,
                               const Power& p, const Env& e) {
  return startedMs && nowMs - startedMs < 250 && !active &&
      p.batteryKnown() && p.voltage >= 3.0f && p.voltage <= 4.5f &&
      p.pct > 0 && p.pct <= 100 && p.currentMa >= 1 && p.currentMa < 400 &&
      e.ok && std::isfinite(e.tempRaw) && std::isfinite(e.tempCorr) &&
      std::isfinite(e.hum) && std::isfinite(e.pressHpa) && std::isfinite(e.altBaro);
}

struct Presence {
  bool bme, bmeIdOk, ina, mpu, display, compass;
  uint8_t bmeAddr, compassAddr, bmeChipId;
};

// Запуск шины и датчиков. coldBoot — после включения (полная проверка), иначе после сна (быстро)
void begin(bool coldBoot);
void pauseMeasurements();
// Average shunt conversions across awake and sleeping parts of a camp cycle.
bool campAveraging(bool enable);
bool triggerSleepPower();
float readSleepMa();
const Presence& presence();
// Only the compass driver updates this. The retry never schedules a wake.
extern bool compassStandbyPending;
// Перепроверить шину (самопроверка раз в минуту)
void busUnavailable();
void rescan();

Env readEnv();
Power readPower(battery::Level& level);
// Ускорение в g. false — MPU6050 не отвечает
bool readAccel(float& ax, float& ay, float& az);
struct MotionSample { float ax, ay, az, gx, gy, gz; bool gyro; };
bool readMotionSample(MotionSample& sample);
// Проверка защёлкнутого прерывания движения без сна ESP32.
bool armMotion(bool sensitive = false);
struct MotionStatus { uint8_t enabled, config, power, status, who, accel, threshold, duration, control; };
bool readMotion(MotionStatus& out);  // чтение INT_STATUS сбрасывает защёлку
void stopMotion();

// Гасим остальные датчики после настройки пробуждения от MPU6050.
void prepareSleep();
// Восстановить обычный опрос, вернуть подтверждённый флаг MOT_INT.
bool clearMotion();

// Калибровка высоты по известной точке; давление на уровне моря хранится в NVS
bool calibrateAltitude(float knownAltM, Env& sample);
void setSeaLevel(float hpa);
void setTemperatureOffset(int16_t hundredths);
float seaLevel();

bool i2cProbe(uint8_t addr);
mpu::Identity probeMpuIdentity();
const mpu::Accel72& accel72();
void displayTransfer(bool ok, bool software);
bool softDisplay();
// Manual, one-shot INT experiment. Never enables automatic motion wake.
const motionprobe::Trial& trial();
motionprobe::History& motionHistory();
void trialStart();
void trialStop(motionprobe::Result why);
void trialStep();
bool trialPrepareSleep(uint64_t nowUs);
void trialWake(motionprobe::Wake cause, uint64_t nowUs);

bool displayNacksOnly(); // Both LCD address probes returned Wire status 2.
uint8_t lastDisplayMask(); // Last powered probe, bit 0 = 0x3e, bit 1 = 0x3f.
bool probeDisplay(); // Only probes while the LCD supply is logically ON.
uint8_t displayAddress(); // 0 when absent or ambiguous (both 0x3E and 0x3F respond)

}  // namespace sensors
