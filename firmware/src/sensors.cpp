#include "sensors.h"

#include "bme280.h"
#include <Adafruit_INA219.h>
#include <Arduino.h>
#include <driver/rtc_io.h>
#include <Wire.h>
#include <Preferences.h>
#include <math.h>

#include "clock.h"
#include "i2c_guard.h"
#include "ina_restore.h"
#include "backlight.h"
#include "dlog.h"
#include "config.h"
#include "pins.h"
#include "compass_usb.h"
#include "qmc5883p.h"

namespace sensors {

// One retained bit of sensor state. A paused wake skips begin() and may
// still owe a verified standby request to a previously running compass.
RTC_DATA_ATTR bool compassStandbyPending=false;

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
constexpr uint8_t ADDR_QMC_P = qmc::Address;
constexpr uint8_t ADDR_HMC = 0x1E;

#ifndef FAKE_SENSORS
bme280::Device bme;
struct BmeBus {
  bool write(uint8_t addr, uint8_t reg, uint8_t value) {
    Wire.beginTransmission(addr);
    const bool encoded = Wire.write(reg) == 1 && Wire.write(value) == 1;
    return Wire.endTransmission() == 0 && encoded;
  }
  bool read(uint8_t addr, uint8_t reg, uint8_t* bytes, uint8_t count) {
    Wire.beginTransmission(addr);
    if (Wire.write(reg) != 1) {
      Wire.endTransmission();
      return false;
    }
    if (Wire.endTransmission(false) != 0 || Wire.requestFrom(addr, count) != count) return false;
    for (unsigned i = 0; i < count; ++i) {
      const int byte = Wire.read();
      if (byte < 0) return false;
      bytes[i] = uint8_t(byte);
    }
    return true;
  }
  void waitMs(unsigned ms) { delay(ms); }
} bmeBus;
#endif
Adafruit_INA219 ina(ADDR_INA);
bool averaging=false;
Presence g_pres{};
float g_seaLevel = DEF_SEA_LEVEL_HPA;
float g_temperatureOffset=0;
bool g_gyroRunning=false;
// A short radio nap keeps this verified accelerometer running. detect()
// probes identity again and checks the live registers before using it.
RTC_DATA_ATTR mpu::Accel72 g_accel72;
RTC_DATA_ATTR motionprobe::Trial probe{};
struct MpuBus {
  bool high() { return digitalRead(PIN_MPU_INT)==HIGH; }
  bool set(uint8_t r,uint8_t value) {
    bool allowed=false;
    for (uint8_t reg:motionprobe::Registers) if (r==reg) allowed=true;
    if (!allowed) return false;
    Wire.beginTransmission(ADDR_MPU);
    Wire.write(r);
    Wire.write(value);
    return Wire.endTransmission()==0;
  }
  void wait() { if (!i2cguard::blocked()) delay(10); }
  void waitMs(unsigned ms) { delay(ms); }
  bool probe(uint8_t addr) { return i2cProbe(addr); }
  bool select(uint8_t reg, bool stop, uint8_t count) {
    Wire.beginTransmission(ADDR_MPU);
    if (Wire.write(reg) != 1) {
      Wire.endTransmission();
      return false;
    }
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
    int16_t values[3];
    for (auto& value : values) {
      const int hi = Wire.read();
      const int lo = Wire.read();
      if (hi < 0 || lo < 0) return false;
      value = int16_t((uint16_t(hi) << 8) | uint8_t(lo));
    }
    a = {values[0], values[1], values[2]};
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

bool writeReg(uint8_t addr, uint8_t reg, uint8_t v) {
  Wire.beginTransmission(addr);
  const bool queued=Wire.write(reg)==1 && Wire.write(v)==1;
  return Wire.endTransmission()==0 && queued;
}

// MPU6050: акселерометр ±2 g, гироскоп ±500 °/с, фильтр 44 Гц. Во сне гироскоп выключен.
bool mpuInit() {
  bool ok=writeReg(ADDR_MPU, 0x6B, 0x00);  // PWR_MGMT_1: проснуться
  delay(5);
  // Attempt the whole safe configuration, including INT disable, on a partial failure.
  ok=writeReg(ADDR_MPU, 0x6C, 0x07) && ok;  // экономный режим: гироскоп выключен
  ok=writeReg(ADDR_MPU, 0x1B, 0x08) && ok;  // GYRO_CONFIG: ±500 °/с
  g_gyroRunning = false;
  ok=writeReg(ADDR_MPU, 0x1A, 0x03) && ok;  // CONFIG: DLPF 44 Гц
  ok=writeReg(ADDR_MPU, 0x1C, 0x00) && ok;  // ACCEL_CONFIG: ±2 g
  return writeReg(ADDR_MPU, 0x38, 0x00) && ok;  // прерывания выкл, пока не спим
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
      if (g_pres.bmeIdOk) break;
    }
  }
  if (i2cProbe(ADDR_QMC)) { g_pres.compass = true; g_pres.compassAddr = ADDR_QMC; }
  else if (i2cProbe(ADDR_QMC_P) && readReg(ADDR_QMC_P, 0x00) == qmc::ChipId) {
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

const motionprobe::Trial& trial() { return probe; }
motionprobe::History& motionHistory() {
  static motionprobe::History history;
  return history;
}
void trialStart() {
  if (probe.dirty) return; // Require a power cycle after an unverified restore.
  rtc_gpio_deinit(gpio_num_t(PIN_MPU_INT));
  pinMode(PIN_MPU_INT,INPUT_PULLDOWN);
  probe.beginWom(millis(),g_accel72.scale());
}
void trialStop(motionprobe::Result why) {
  if (!probe.active() && probe.dirty) return;
  if (!probe.active()) probe={};
  probe.finish(mpuBus,why);
  pinMode(PIN_MPU_INT,INPUT_PULLDOWN);
}
void trialStep() {
  const auto before=probe.stage;
  probe.tick(mpuBus,millis());
  if (before==motionprobe::Stage::Drain && probe.stage==motionprobe::Stage::Warm)
    pinMode(PIN_MPU_INT,INPUT_PULLUP);  // WOM is latched active low
  if (!probe.active()) pinMode(PIN_MPU_INT,INPUT_PULLDOWN);
}
bool trialPrepareSleep(uint64_t nowUs) {
  uint8_t status;
  if (!probe.sleeping() || !probe.status(mpuBus,status,motionprobe::Step::BeforeSleep) || (status&motionprobe::Mot)) return false;
  probe.sleepAt=nowUs;
  return true;
}
void trialWake(motionprobe::Wake cause,uint64_t nowUs) {
  rtc_gpio_deinit(gpio_num_t(PIN_MPU_INT));
  pinMode(PIN_MPU_INT,INPUT_PULLUP);
  probe.wake(mpuBus,cause,nowUs);
  pinMode(PIN_MPU_INT,INPUT_PULLDOWN);
}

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
  if (coldBoot) g_accel72={};
  detect();
  bme.reset();  // configure on the first actual measurement
  averaging=false;
  if (g_pres.ina) {
    g_pres.ina=ina.begin(&Wire);
    if (g_pres.ina) ina.setCalibration_16V_400mA();
  }
  if (g_pres.mpu && !g_accel72.ready()) mpuInit();
  if (g_pres.compass && g_pres.compassAddr == ADDR_QMC) {
    // Компас пока не используется (счисление по шагам — следующий этап): держим в standby
    writeReg(ADDR_QMC, 0x0B, 0x01);
    writeReg(ADDR_QMC, 0x09, 0x00);
  }
  compassusb::begin();
  (void)coldBoot;
#endif
}

const Presence& presence() { return g_pres; }

#ifndef FAKE_SENSORS  // INA219 active and sleep register I/O
namespace {
// In normal operation both channels are read together once per request.
// MODE=011 retriggers on every CONFIG write, then the ADC powers down.
// Preserve the rolling average across short camp naps (MODE=111) and the
// separate long sleep conversion in sleep_power::Config.
constexpr uint16_t InaNormal = INA219_CONFIG_BVOLTAGERANGE_16V | INA219_CONFIG_GAIN_1_40MV |
    INA219_CONFIG_BADCRES_12BIT | INA219_CONFIG_SADCRES_12BIT_1S_532US |
    INA219_CONFIG_MODE_SANDBVOLT_TRIGGERED;
constexpr uint16_t InaCamp = INA219_CONFIG_BVOLTAGERANGE_16V | INA219_CONFIG_GAIN_1_40MV |
    INA219_CONFIG_BADCRES_12BIT | INA219_CONFIG_SADCRES_12BIT_128S_69MS |
    INA219_CONFIG_MODE_SANDBVOLT_CONTINUOUS;

bool writeInaConfig(uint16_t value) {
  Wire.beginTransmission(ADDR_INA);
  const bool queued = Wire.write(INA219_REG_CONFIG) == 1 &&
      Wire.write(uint8_t(value >> 8)) == 1 && Wire.write(uint8_t(value)) == 1;
  return Wire.endTransmission() == 0 && queued;
}

bool readInaWord(uint8_t reg, uint16_t& word) {
  Wire.beginTransmission(ADDR_INA);
  if (Wire.write(reg) != 1) {
    Wire.endTransmission();
    return false;
  }
  if (Wire.endTransmission(false) != 0 ||
      Wire.requestFrom(ADDR_INA, uint8_t(2)) != 2) return false;
  const int hi = Wire.read(), lo = Wire.read();
  if (hi < 0 || lo < 0) return false;
  word = (uint16_t(hi) << 8) | uint16_t(lo);
  return true;
}

bool readActivePower(Power& p) {
  if (!averaging) {
    // Restore the complete range even after a reset. Keep the existing
    // normal-conversion delay. Never restart a rolling camp conversion.
    if (!writeInaConfig(InaNormal)) return false;
    delay(2);
  }
  uint16_t config, bus, shunt;
  if (!readInaWord(INA219_REG_CONFIG, config)) return false;
  if (config != (averaging ? InaCamp : InaNormal)) {
    if (averaging) writeInaConfig(InaCamp); // retry the reading on the next tick
    return false;
  }
  if (!readInaWord(INA219_REG_BUSVOLTAGE, bus)) return false;
  // Two 12-bit conversions take about 1064 us. delay(2) can return near
  // the first millisecond boundary. Retry CNVR once without retriggering.
  if (!averaging && (bus & 0x8006)==0) {
    delay(1);
    if (!readInaWord(INA219_REG_BUSVOLTAGE, bus)) return false;
  }
  if ((bus & 0x8006) != 2 ||
      !readInaWord(INA219_REG_SHUNTVOLTAGE, shunt)) return false;
  const int16_t raw = int16_t(shunt);
  if (raw < -4096 || raw > 4095) return false; // impossible at gain 1
  // Use the same signed R100 shunt sample for voltage and current.
  // This is equivalent to CAL=8192, CURRENT=2*raw at 50 uA/count,
  // but does not depend on a second conversion or a calibration write.
  p.voltage = float(((bus >> 3) * 4) * 0.001) + float(raw * 0.01) / 1000.0f;
  // Preserve voltage-based protection at the current limit. A clipped
  // or overflowed current is unavailable for forecasts and charge totals.
  if (!(bus & 1) && raw > -4000 && raw < 4000) p.currentMa = raw / 10.0f;
  return true;
}
}  // namespace
#endif

bool campAveraging(bool enable) {
#ifndef FAKE_SENSORS
  static sleep_power::InaRestore restore;
  if (enable==averaging) return true;
  if (!g_pres.ina) return false;
  if (!enable) {
    if (!restore.apply(ina, millis())) return false;
    averaging=false;
    return true;
  }
  // A new averaging session must always get an immediate restore attempt.
  restore.reset();
  averaging=writeInaConfig(InaCamp);
  return averaging;
#else
  return !enable;
#endif
}

bool triggerSleepPower() {
#ifndef FAKE_SENSORS
  return g_pres.ina && writeInaConfig(sleep_power::Config);
#else
  return false;
#endif
}

float readSleepMa() {
#ifndef FAKE_SENSORS
  uint16_t config, bus, shunt;
  if (readInaWord(INA219_REG_CONFIG, config) && readInaWord(INA219_REG_BUSVOLTAGE, bus) &&
      readInaWord(INA219_REG_SHUNTVOLTAGE, shunt))
    return sleep_power::estimateMa(config, bus, shunt);
#endif
  return NAN;
}

void pauseMeasurements() {
  averaging=false;
  compassusb::stop();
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

void busUnavailable() {
#ifndef FAKE_SENSORS
  // Keep the last verified Accel72 state for recheck, but do not feed a
  // missing device to the sampling loop, sleep policy or self-test.
  g_pres = {};
  bme.reset();
  averaging=false;
#endif
}

void rescan() {
#ifndef FAKE_SENSORS
  bool hadIna = g_pres.ina;
  const bool hadQmc = g_pres.compass && g_pres.compassAddr==ADDR_QMC_P;
  const bool hadFullMpu = g_pres.mpu && !g_accel72.ready();
  // A write-only display has no address response. Its health follows
  // completed frames instead, including across idle and timer wakes.
  if (g_pres.display && !g_softDisplay && backlight::on() && !backlight::settleRemainingMs()) probeDisplay();
  detect();
  if (!g_pres.bmeIdOk) bme.reset();
  // A returning BME initializes independently without restarting INA or MPU.
  if (!hadIna && g_pres.ina) begin(false);
  else {
    if (!hadFullMpu && g_pres.mpu && !g_accel72.ready()) mpuInit();
    // A QMC absent during startup also missed standby and the saved calibration.
    if (!hadQmc && g_pres.compass && g_pres.compassAddr==ADDR_QMC_P)
      compassusb::begin();
  }
#endif
}

Env readEnv() {
  Env e{};
  e.tempInternal = TEMP_SELF_HEAT_K != 0 ? temperatureRead() : NAN;
#ifdef FAKE_SENSORS
  e.ok = true;
  e.tempCorr = fakeTemp();
  e.tempRaw = e.tempCorr + 1.5f;
  e.hum = fminf(95, 60 + (6.5f - e.tempCorr) * 5);
  e.pressHpa = 1012.0f - (millis() / 3600000.0f) * 0.8f;
#else
  bme280::Reading sample;
  if (!(g_pres.bme && g_pres.bmeIdOk) || !bme.measure(bmeBus, g_pres.bmeAddr, sample)) {
    e.ok = false;
    e.tempRaw = e.tempCorr = e.hum = e.pressHpa = e.altBaro = NAN;
    return e;
  }
  e.ok = true;
  e.tempRaw = sample.temperatureC;
  e.hum = sample.humidity;
  e.pressHpa = sample.pressureHpa;
  // Перегрев корпуса: оцениваем по внутренним датчикам (ESP32-S3 и MPU6050) против BME280.
  // Коэффициент — стартовый, подобрать по замерам (ТЗ, раздел 5)
  float inner = e.tempInternal;
  float mt = TEMP_SELF_HEAT_K != 0 && g_pres.mpu && !g_accel72.ready() ? mpuTemp() : NAN;
  if (!isnan(mt)) inner = (inner + mt) / 2;
  float heat = TEMP_SELF_HEAT_K * (inner - e.tempRaw);
  if (heat < 0 || isnan(heat)) heat = 0;
  e.tempCorr = e.tempRaw - heat;
#endif
  e.tempCorr += g_temperatureOffset;
  e.altBaro = 44330.0f * (1.0f - powf(e.pressHpa / g_seaLevel, 1.0f / 5.255f));
  return e;
}

Power readPower(battery::Level& level) {
  Power p{};
#ifdef FAKE_SENSORS
  p.ok = true;
  float hours = millis() / 3600000.0f;
  p.voltage = 4.05f - hours * 0.02f;
  p.currentMa = 35.0f;
#else
  p.voltage = p.currentMa = NAN;
  p.ok = g_pres.ina && readActivePower(p);
  p.checkUsbInput(HWCDC::isPlugged());
  static bool warned = false;
  if (p.currentMa < -5 && !warned) {
    warned = true;
    LOGW(M_SENS, "INA219: ток %.1f мА — отрицательный, VIN+ и VIN- перепутаны?", p.currentMa);
  }
#endif
  p.estimatePercent(level, clockx::uptimeS(), BATT_RISE_STEP_S);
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
  // A complete transfer of six 00 or FF bytes is not a gravity sample.
  // Feeding repeated empty frames can start a false walking burst.
  if (!mpuBus.axes(sample) || !sample.valid()) return false;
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
bool armMotion(bool sensitive) {
#ifndef FAKE_SENSORS
  if (!g_pres.mpu || g_accel72.ready()) return false;
  const auto fail=[]() {
    writeReg(ADDR_MPU,0x38,0x00); // best effort if INT_ENABLE already reached the chip
    return false;
  };
  if (!mpuInit()) return fail();
  // Сначала проверяем обычный motion detector без CYCLE/LP_WAKE 1,25 Гц.
  // Редкие отсчёты могли пропускать короткое движение; экономию вернём после замеров.
  const uint8_t threshold=sensitive ? 1 : 20; // 2 мг, 1 мс или 40 мг, 20 мс
  delay(100);
  if (!writeReg(ADDR_MPU, 0x1C, 0x04) || // ACCEL_HPF 0,63 Гц
      !writeReg(ADDR_MPU, 0x1F, threshold) ||
      !writeReg(ADDR_MPU, 0x20, threshold) ||
      !writeReg(ADDR_MPU, 0x37, 0x20)) return fail(); // HIGH, до чтения INT_STATUS
  delay(100);
  uint8_t status;
  if (!mpuBus.reg(0x3A,status) || !writeReg(ADDR_MPU,0x38,0x40)) return fail();
  // An ACK alone cannot confirm a latched high interrupt after an MPU reset.
  const auto check=[](uint8_t reg,uint8_t expected) {
    uint8_t value;
    return mpuBus.reg(reg,value) && value==expected;
  };
  if (!check(0x6B,0x00) || !check(0x6C,0x07) || !check(0x1C,0x04) ||
      !check(0x1F,threshold) || !check(0x20,threshold) ||
      !check(0x37,0x20) || !check(0x38,0x40)) return fail();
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

void prepareSleep() {
#ifndef FAKE_SENSORS
  compassusb::stop();
  if (g_accel72.ready()) {
    g_accel72.stop(mpuBus);
    g_pres.mpu = false;
  }
  if (g_pres.ina) ina.powerSave(true);
#endif
}

bool clearMotion() {
#ifndef FAKE_SENSORS
  if (g_pres.mpu && !g_accel72.ready()) {
    uint8_t status;
    const bool moved=mpuBus.reg(0x3A,status) && status!=0xFF && (status&0x40);
    mpuInit();
    return moved;
  }
#endif
  return false;
}

void setTemperatureOffset(int16_t hundredths) { g_temperatureOffset=hundredths/100.0f; }

void setSeaLevel(float hpa) { g_seaLevel = hpa; }
float seaLevel() { return g_seaLevel; }

bool calibrateAltitude(float knownAltM, Env& sample) {
  Env e = readEnv();
  if (!e.ok || !(e.pressHpa >= 300.0f && e.pressHpa <= 1100.0f)) return false;
  const float sea = e.pressHpa / powf(1.0f - knownAltM / 44330.0f, 5.255f);
  if (!isfinite(sea) || sea <= 0) return false;
  // The next GPS check must see the calibrated altitude, even if the
  // next periodic environmental reading is still several seconds away.
  g_seaLevel = sea;
  sample = e;
  sample.altBaro = knownAltM;
  return true;
}

}  // namespace sensors
