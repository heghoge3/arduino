#include "sensors.h"

#include <Adafruit_BME280.h>
#include <Adafruit_INA219.h>
#include <Arduino.h>
#include <Wire.h>
#include <Preferences.h>
#include <math.h>

#include "clock.h"
#include "backlight.h"
#include "dlog.h"
#include "config.h"
#include "pins.h"
#include "compass.h"

namespace sensors {

namespace {

constexpr uint8_t ADDR_INA = 0x40;
constexpr uint8_t ADDR_MPU = mpu::Address; // V2: AD0 must be HIGH; 0x68 belongs exclusively to DS3231.
// Last known discovery survives timer/motion deep sleep. OFF is not evidence of
// absence; a visible-screen request always performs a fresh powered probe.
RTC_DATA_ATTR uint8_t g_displayAddress=0; // Actual ACK only.
RTC_DATA_ATTR bool g_softDisplay=false;    // Completed a write-only frame.
uint8_t g_displayMask=0;
bool g_displayNacksOnly=false;
uint8_t probeStatus(uint8_t addr) {
  Wire.beginTransmission(addr);
  return Wire.endTransmission();
}
bool detectDisplay() {
  g_displayNacksOnly=false;
  if (!backlight::on() || backlight::settleRemainingMs()) return g_displayAddress!=0;
  const uint8_t left=probeStatus(0x3e), right=probeStatus(0x3f);
  // Arduino-ESP32 Wire: 2 = address NACK, 4/5 = error or timeout.
  g_displayNacksOnly = left == 2 && right == 2;
  const bool a=left==0, b=right==0;
  g_displayMask = (a ? 1 : 0) | (b ? 2 : 0);
  g_displayAddress=(a!=b)?(a?0x3E:0x3F):0;
  return g_displayAddress!=0;
}
constexpr uint8_t ADDR_QMC = 0x0D;
constexpr uint8_t ADDR_QMC_P = 0x2C;
constexpr uint8_t ADDR_HMC = 0x1E;

Adafruit_BME280 bme;
Adafruit_INA219 ina(ADDR_INA);
Presence g_pres{};
float g_seaLevel = DEF_SEA_LEVEL_HPA;
float g_temperatureOffset=0;
compass::Calibration g_compassCal;
compass::Recorder g_compassRecorder;
bool g_calibrating = false;
uint32_t g_calStarted = 0, g_headingAt = 0;
float g_heading = NAN;
bool g_gyroRunning=false;
mpu::Accel72 g_accel72;
struct MpuBus {
  void wait() { delay(10); }
  void waitMs(unsigned ms) { delay(ms); }
  bool probe(uint8_t addr) { return i2cProbe(addr); }
  bool select(uint8_t reg, bool stop, uint8_t count) {
    Wire.beginTransmission(ADDR_MPU);
    Wire.write(reg);
    if (Wire.endTransmission(stop) != 0) return false;
    if (stop) delay(1);
    return Wire.requestFrom(ADDR_MPU, count) == count;
  }
  bool read(uint8_t addr, uint8_t r, bool stop, uint8_t& result) {
    if (addr != ADDR_MPU || !select(r, stop, 1)) return false;
    const int value = Wire.read();
    if (value < 0) return false;
    result = uint8_t(value);
    return true;
  }
  bool reg(uint8_t r, uint8_t& value) { return read(ADDR_MPU, r, false, value); }
  bool setPower(uint8_t value) {
    Wire.beginTransmission(ADDR_MPU);
    Wire.write(0x6b);
    Wire.write(value);
    return Wire.endTransmission() == 0;
  }
  bool axes(mpu::Axes& a) {
    if (!select(0x3b, false, 6)) return false;
    auto axis = []() -> int16_t {
      const uint8_t hi = Wire.read();
      const uint8_t lo = Wire.read();
      return int16_t((uint16_t(hi) << 8) | lo);
    };
    a = {axis(), axis(), axis()};
    return true;
  }
} mpuBus;

uint8_t readReg(uint8_t addr, uint8_t reg) {
  Wire.beginTransmission(addr);
  Wire.write(reg);
  if (Wire.endTransmission(false) != 0) return 0;
  if (Wire.requestFrom(addr, (uint8_t)1) != 1) return 0;
  return Wire.read();
}

void writeReg(uint8_t addr, uint8_t reg, uint8_t v) {
  Wire.beginTransmission(addr);
  Wire.write(reg);
  Wire.write(v);
  Wire.endTransmission();
}

// MPU6050: акселерометр ±2 g, гироскоп ±500 °/с, фильтр 44 Гц. Во сне гироскоп выключен.
void mpuInit() {
  writeReg(ADDR_MPU, 0x6B, 0x00);  // PWR_MGMT_1: проснуться
  delay(5);
  writeReg(ADDR_MPU, 0x6C, 0x07);  // экономный режим: гироскоп выключен
  writeReg(ADDR_MPU, 0x1B, 0x08);  // GYRO_CONFIG: ±500 °/с
  g_gyroRunning = false;
  writeReg(ADDR_MPU, 0x1A, 0x03);  // CONFIG: DLPF 44 Гц
  writeReg(ADDR_MPU, 0x1C, 0x00);  // ACCEL_CONFIG: ±2 g
  writeReg(ADDR_MPU, 0x38, 0x00);  // прерывания выкл, пока не спим
}

float mpuTemp() {
  Wire.beginTransmission(ADDR_MPU);
  Wire.write(0x41);
  if (Wire.endTransmission(false) != 0 || Wire.requestFrom(ADDR_MPU, (uint8_t)2) != 2) return NAN;
  int16_t raw = (Wire.read() << 8) | Wire.read();
  return raw / 340.0f + 36.53f;
}

void detect() {
  g_pres = Presence{};
  // The UI owns discovery and its delayed retry. Use its last result here.
  g_pres.display = g_displayAddress != 0 || g_softDisplay;
  g_pres.ina = i2cProbe(ADDR_INA);
  const auto id = probeMpuIdentity();
  if (id.candidate72() && g_accel72.ready()) {
    // A minute check during a hike must not require the board to be at rest.
    g_pres.mpu = g_accel72.recheck(mpuBus);
  } else {
    g_pres.mpu = g_accel72.begin(mpuBus, id) || id.recognized();
  }
  for (uint8_t a : {(uint8_t)0x76, (uint8_t)0x77}) {
    if (i2cProbe(a)) {
      g_pres.bme = true;
      g_pres.bmeAddr = a;
      g_pres.bmeChipId = readReg(a, 0xD0);
      g_pres.bmeIdOk = g_pres.bmeChipId == 0x60;  // 0x58 — это BMP280 без влажности
      break;
    }
  }
  if (i2cProbe(ADDR_QMC)) { g_pres.compass = true; g_pres.compassAddr = ADDR_QMC; }
  else if (i2cProbe(ADDR_QMC_P) && readReg(ADDR_QMC_P, 0x00) == 0x80) {
    g_pres.compass = true;
    g_pres.compassAddr = ADDR_QMC_P;
  }
  else if (i2cProbe(ADDR_HMC)) { g_pres.compass = true; g_pres.compassAddr = ADDR_HMC; }
}

#ifdef FAKE_SENSORS
// ---- Эмуляция: плата без датчиков ----
float fakeTemp() {
  // Местное время ≈ UTC+3: после 17 ч температура уходит вниз
  float h = fmodf((clockx::now() % 86400) / 3600.0f + 3.0f, 24.0f);
  float evening = h >= 17 ? fminf((h - 17) / 3.0f, 1.0f) : (h < 6 ? 1.0f : 0.0f);
  return 6.5f - 6.0f * evening + 0.2f * sinf(millis() / 60000.0f);
}
#endif

}  // namespace

mpu::Identity probeMpuIdentity() {
  return mpu::identify(mpuBus);
}

const mpu::Accel72& accel72() { return g_accel72; }

bool displayNacksOnly() { return g_displayNacksOnly; }
uint8_t lastDisplayMask() { return g_displayMask; }
uint8_t displayAddress() { return g_displayAddress; }
bool probeDisplay() {
  g_softDisplay = false;
  g_pres.display = detectDisplay();
  return g_pres.display;
}

void displayTransfer(bool ok, bool software) {
  if (!ok) g_displayAddress = 0;
  g_softDisplay = ok && software;
  g_pres.display = ok;
}

bool softDisplay() { return g_softDisplay; }

bool i2cProbe(uint8_t addr) {
  if ((addr==0x3e || addr==0x3f) &&
      (!backlight::on() || backlight::settleRemainingMs())) return false;
  return probeStatus(addr) == 0;
}

void begin(bool coldBoot) {
  // Shared I2C is initialized before clockx::begin; do not reset it here.
#ifdef FAKE_SENSORS
  g_pres = Presence{true, true, true, true, g_displayAddress != 0 || g_softDisplay, true, 0x76, ADDR_QMC, 0x60};
  (void)coldBoot;
  return;
#else
  detect();
  if (g_pres.bme && g_pres.bmeIdOk && bme.begin(g_pres.bmeAddr, &Wire)) {
    // Принудительный режим: меряет по запросу и сразу засыпает (~0,1 мкА)
    bme.setSampling(Adafruit_BME280::MODE_FORCED, Adafruit_BME280::SAMPLING_X2, Adafruit_BME280::SAMPLING_X4,
                    Adafruit_BME280::SAMPLING_X1, Adafruit_BME280::FILTER_OFF);
  }
  if (g_pres.ina && ina.begin(&Wire)) ina.setCalibration_16V_400mA();
  if (g_pres.mpu && !g_accel72.ready()) mpuInit();
  if (g_pres.compass && g_pres.compassAddr == ADDR_QMC) {
    // Компас пока не используется (счисление по шагам — следующий этап): держим в standby
    writeReg(ADDR_QMC, 0x0B, 0x01);
    writeReg(ADDR_QMC, 0x09, 0x00);
  }
  if (g_pres.compass && g_pres.compassAddr == ADDR_QMC_P) {
    // Экономный режим: магнитометр не нужен для GPS/шагов.
    writeReg(ADDR_QMC_P, 0x0A, 0x00);
    Preferences prefs;
    if (prefs.begin("compass", true)) {
      if (prefs.getBytesLength("cal") == sizeof(g_compassCal)) prefs.getBytes("cal", &g_compassCal, sizeof(g_compassCal));
      prefs.end();
    }
    g_heading = NAN;
  }
  (void)coldBoot;
#endif
}

const Presence& presence() { return g_pres; }

void pauseMeasurements() {
#ifndef FAKE_SENSORS
  if (g_accel72.ready()) {
    g_accel72.stop(mpuBus);
    g_pres.mpu = false;
  } else if (g_pres.mpu) {
    writeReg(ADDR_MPU, 0x38, 0x00);
    writeReg(ADDR_MPU, 0x6B, 0x40);
  }
  // INA219 CONFIG, power-down mode. begin() restores the calibrated configuration.
  Wire.beginTransmission(ADDR_INA);
  Wire.write(0x00);
  Wire.write(0x39);
  Wire.write(0x98);
  Wire.endTransmission();
#endif
}

void rescan() {
#ifndef FAKE_SENSORS
  bool hadBme = g_pres.bme && g_pres.bmeIdOk;
  bool hadIna = g_pres.ina;
  const bool hadFullMpu = g_pres.mpu && !g_accel72.ready();
  // A write-only display has no address response. Its health follows
  // completed frames instead, including across idle and timer wakes.
  if (g_pres.display && !g_softDisplay && backlight::on() && !backlight::settleRemainingMs()) probeDisplay();
  detect();
  // Датчик появился (переподключили провод) — запустить заново
  if ((!hadBme && g_pres.bme && g_pres.bmeIdOk) || (!hadIna && g_pres.ina)) begin(false);
  else if (!hadFullMpu && g_pres.mpu && !g_accel72.ready()) mpuInit();
#endif
}

Env readEnv() {
  Env e{};
  e.tempInternal = temperatureRead();
#ifdef FAKE_SENSORS
  e.ok = true;
  e.tempCorr = fakeTemp();
  e.tempRaw = e.tempCorr + 1.5f;
  e.hum = fminf(95, 60 + (6.5f - e.tempCorr) * 5);
  e.pressHpa = 1012.0f - (millis() / 3600000.0f) * 0.8f;
#else
  if (!(g_pres.bme && g_pres.bmeIdOk) || !bme.takeForcedMeasurement()) {
    e.ok = false;
    e.tempRaw = e.tempCorr = e.hum = e.pressHpa = e.altBaro = NAN;
    return e;
  }
  e.ok = true;
  e.tempRaw = bme.readTemperature();
  e.hum = bme.readHumidity();
  e.pressHpa = bme.readPressure() / 100.0f;
  // Перегрев корпуса: оцениваем по внутренним датчикам (ESP32-S3 и MPU6050) против BME280.
  // Коэффициент — стартовый, подобрать по замерам (ТЗ, раздел 5)
  float inner = e.tempInternal;
  float mt = g_pres.mpu && !g_accel72.ready() ? mpuTemp() : NAN;
  if (!isnan(mt)) inner = (inner + mt) / 2;
  float heat = TEMP_SELF_HEAT_K * (inner - e.tempRaw);
  if (heat < 0 || isnan(heat)) heat = 0;
  e.tempCorr = e.tempRaw - heat;
#endif
  e.tempCorr += g_temperatureOffset;
  e.altBaro = 44330.0f * (1.0f - powf(e.pressHpa / g_seaLevel, 1.0f / 5.255f));
  return e;
}

uint8_t batteryPercent(float v) {
  // Кривая разряда Li-ion в покое: напряжение → %
  static const float V[] = {3.30f, 3.50f, 3.62f, 3.68f, 3.72f, 3.75f, 3.79f, 3.84f, 3.90f, 3.97f, 4.05f, 4.15f};
  static const uint8_t P[] = {0, 5, 10, 20, 30, 40, 50, 60, 70, 80, 90, 100};
  if (v <= V[0]) return 0;
  for (int i = 1; i < 12; i++) {
    if (v <= V[i]) return P[i - 1] + (uint8_t)((v - V[i - 1]) / (V[i] - V[i - 1]) * (P[i] - P[i - 1]));
  }
  return 100;
}

Power readPower() {
  Power p{};
#ifdef FAKE_SENSORS
  p.ok = true;
  float hours = millis() / 3600000.0f;
  p.voltage = 4.05f - hours * 0.02f;
  p.currentMa = 35.0f;
#else
  if (!g_pres.ina) {
    p.ok = false;
    p.voltage = NAN;
    p.currentMa = NAN;
    p.pct = 100;  // не знаем — не уходим в экономию
    return p;
  }
  ina.powerSave(false);
  delay(2);
  p.ok = true;
  // Напряжение на аккумуляторе = после шунта + падение на шунте
  p.voltage = ina.getBusVoltage_V() + ina.getShuntVoltage_mV() / 1000.0f;
  p.currentMa = ina.getCurrent_mA();
  p.checkUsbInput(HWCDC::isPlugged());
  static bool warned = false;
  if (p.currentMa < -5 && !warned) {
    warned = true;
    LOGW(M_SENS, "INA219: ток %.1f мА — отрицательный, VIN+ и VIN- перепутаны?", p.currentMa);
  }
#endif
  p.pct = batteryPercent(p.voltage);
  return p;
}

bool readAccel(float& ax, float& ay, float& az) {
#ifdef FAKE_SENSORS
  // Ходьба 10 мин, стоим 3 мин: синус 1,8 Гц по вертикали
  uint32_t t = millis();
  bool walking = (t / 1000) % 780 < 600;
  ax = 0.02f;
  ay = 0.01f;
  az = 1.0f + (walking ? 0.35f * sinf(2 * PI * 1.8f * t / 1000.0f) : 0.0f);
  return true;
#else
  if (!g_pres.mpu) return false;
  mpu::Axes sample;
  if (!mpuBus.axes(sample) || (g_accel72.ready() && !sample.valid())) return false;
  const float scale = g_accel72.ready() ? g_accel72.scale() : 16384.0f;
  ax = sample.x / scale;
  ay = sample.y / scale;
  az = sample.z / scale;
  return true;
#endif
}

bool readMotionSample(MotionSample& s) {
#ifdef FAKE_SENSORS
  s.gx=s.gy=s.gz=0; s.gyro=false;
  return readAccel(s.ax,s.ay,s.az);
#else
  if (!g_pres.mpu) return false;
  if (g_accel72.ready()) {
    s = {};
    return readAccel(s.ax, s.ay, s.az);
  }
  Wire.beginTransmission(ADDR_MPU); Wire.write(0x3B);
  if (Wire.endTransmission(false) || Wire.requestFrom(ADDR_MPU,(uint8_t)14)!=14) return false;
  int16_t raw[7];
  for (int j=0;j<7;j++) { uint8_t hi=Wire.read(),lo=Wire.read(); raw[j]=(int16_t)((uint16_t)hi<<8|lo); }
  s.ax=raw[0]/16384.0f; s.ay=raw[1]/16384.0f; s.az=raw[2]/16384.0f;
  s.gx=raw[4]/65.5f; s.gy=raw[5]/65.5f; s.gz=raw[6]/65.5f; s.gyro=g_gyroRunning;
  return true;
#endif
}
void pollCompass(float offset, bool inverted) {
#ifndef FAKE_SENSORS
  if (g_calibrating && millis() - g_calStarted > 180000) {
    g_calibrating = false; LOGW(M_SENS, "калибровка компаса отменена: тайм-аут");
  }
  if (!g_pres.compass || g_pres.compassAddr != ADDR_QMC_P) return;
  uint8_t status = readReg(ADDR_QMC_P, 0x09);
  if (status & 0x02) { g_heading = NAN; return; }
  if (!(status & 0x01)) return;
  Wire.beginTransmission(ADDR_QMC_P); Wire.write(0x01);
  if (Wire.endTransmission(false) || Wire.requestFrom(ADDR_QMC_P, (uint8_t)6) != 6) { g_heading = NAN; return; }
  float m[3];
  for (int i = 0; i < 3; i++) {
    uint8_t lo = Wire.read(), hi = Wire.read();
    m[i] = (int16_t)((uint16_t)hi << 8 | lo);
    if (fabsf(m[i]) >= 32760) { g_heading = NAN; return; }
  }
  if (g_calibrating) {
    g_compassRecorder.add(m);
    g_heading = NAN;
    return;
  }
  float gravity[3];
  if (!readAccel(gravity[0], gravity[1], gravity[2])) { g_heading = NAN; return; }
  float candidate = compass::heading(g_compassCal, m, gravity, offset, inverted);
  if (isfinite(candidate)) { g_heading = candidate; g_headingAt = millis(); }
#else
  (void)offset; (void)inverted;
#endif
}

float compassHeading() { return !g_calibrating && millis() - g_headingAt <= 2000 ? g_heading : NAN; }
bool compassCalibrating() { return g_calibrating; }
bool compassReady() { return g_pres.compass && g_pres.compassAddr == ADDR_QMC_P && compass::valid(g_compassCal); }
bool calibrateCompass(bool start) {
  if (!g_pres.compass || g_pres.compassAddr != ADDR_QMC_P) return false;
  if (start) {
    g_compassRecorder.reset(); g_calibrating = true; g_calStarted = millis(); g_heading = NAN;
    return true;
  }
  if (!g_calibrating || millis() - g_calStarted < 20000) return false;
  float g[3]; compass::Calibration candidate;
  if (!readAccel(g[0], g[1], g[2]) || !g_compassRecorder.finish(g, candidate)) return false;
  Preferences prefs;
  if (!prefs.begin("compass", false)) return false;
  bool saved = prefs.putBytes("cal", &candidate, sizeof(candidate)) == sizeof(candidate);
  prefs.end();
  if (!saved) return false;
  g_compassCal = candidate; g_calibrating = false; g_heading = NAN;
  LOGI(M_SENS, "калибровка компаса сохранена: %lu отсчётов", (unsigned long)g_compassRecorder.samples());
  return true;
}

bool armMotion(bool sensitive) {
#ifndef FAKE_SENSORS
  if (!g_pres.mpu || g_accel72.ready()) return false;
  mpuInit();
  writeReg(ADDR_MPU, 0x6C, 0x07); g_gyroRunning=false; // сон/диагностика MOT — без гироскопа
  // Сначала проверяем обычный motion detector без CYCLE/LP_WAKE 1,25 Гц.
  // Редкие отсчёты могли пропускать короткое движение; экономию вернём после замеров.
  delay(100);
  writeReg(ADDR_MPU, 0x1C, 0x04);  // ACCEL_HPF 0,63 Гц
  writeReg(ADDR_MPU, 0x1F, sensitive ? 1 : 20);  // тест: 2 мг; сон: 40 мг
  writeReg(ADDR_MPU, 0x20, sensitive ? 1 : 20);  // тест: 1 мс; сон: 20 мс
  writeReg(ADDR_MPU, 0x37, 0x20);  // активный HIGH, защёлка до чтения INT_STATUS
  delay(100);
  readReg(ADDR_MPU, 0x3A);
  writeReg(ADDR_MPU, 0x38, 0x40);  // MOT_INT
  return true;
#else
  (void)sensitive;
  return false;
#endif
}

bool readMotion(MotionStatus& out) {
#ifndef FAKE_SENSORS
  if (!g_pres.mpu || g_accel72.ready()) return false;
  out.enabled = readReg(ADDR_MPU, 0x38);
  out.config = readReg(ADDR_MPU, 0x37);
  out.power = readReg(ADDR_MPU, 0x6B);
  out.who = readReg(ADDR_MPU, 0x75);
  out.accel = readReg(ADDR_MPU, 0x1C);
  out.threshold = readReg(ADDR_MPU, 0x1F);
  out.duration = readReg(ADDR_MPU, 0x20);
  out.control = readReg(ADDR_MPU, 0x69);
  out.status = readReg(ADDR_MPU, 0x3A);
  return true;
#else
  (void)out;
  return false;
#endif
}

void stopMotion() { clearMotion(); }

bool prepareSleep() {
#ifndef FAKE_SENSORS
  if (g_pres.compass && g_pres.compassAddr == ADDR_QMC_P) writeReg(ADDR_QMC_P, 0x0A, 0x00);
  const bool armed = armMotion(true);  // тот же детектор, для которого на плате подтверждены MOT=1 и INT=HIGH
  if (g_accel72.ready()) {
    g_accel72.stop(mpuBus);
    g_pres.mpu = false;
  }
  if (g_pres.ina) ina.powerSave(true);
  return armed;
#else
  return false;
#endif
}

void clearMotion() {
#ifndef FAKE_SENSORS
  if (g_pres.mpu && !g_accel72.ready()) {
    readReg(ADDR_MPU, 0x3A);
    mpuInit();
  }
#endif
}

void setTemperatureOffset(int16_t hundredths) { g_temperatureOffset=hundredths/100.0f; }

void setSeaLevel(float hpa) { g_seaLevel = hpa; }
float seaLevel() { return g_seaLevel; }

void calibrateAltitude(float knownAltM) {
  Env e = readEnv();
  if (!e.ok) return;
  g_seaLevel = e.pressHpa / powf(1.0f - knownAltM / 44330.0f, 5.255f);
}

}  // namespace sensors
