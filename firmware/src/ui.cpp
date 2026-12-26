#include "ui.h"

#include <Arduino.h>
#include <U8g2lib.h>
#include <math.h>
#include <utility>

#include "app.h"
#include "backlight.h"
#include "lcd_power.h"
#include "lcd_bus.h"
#include "clock.h"
#include "compass_lcd.h"
#include "compass_usb.h"
#include "config.h"
#include "gps.h"
#include "pins.h"
#include "power.h"
#include "radio.h"
#include "storage.h"
#include "hike_menu.h"

namespace ui {

namespace {

// The full R0 framebuffer is set up by U8g2's constructor. For GM12864
// use our own init and page transfers, without a second JLX reset.
U8G2_ST7567_JLX12864_F_HW_I2C oled(U8G2_R0, U8X8_PIN_NONE);
struct LcdBackend {
  bool powered() { return backlight::on(); }
  bool powerOn() { return backlight::set(true); }
  void powerOff() { backlight::set(false); }
  bool settled() { return powered() && !backlight::settleRemainingMs(); }
  uint32_t now() { return millis(); }
  uint32_t frames = 0;
  uint16_t softAcks = 0;
  bool gm = false;
  uint8_t probe() {
    frames = softAcks = 0;
    gm = false;
    return sensors::probeDisplay() ? sensors::displayAddress() : 0;
  }
  bool nacksOnly() { return sensors::displayNacksOnly(); }
  bool gmTransfer(bool software, bool init) {
    if (!settled() || !oled.getBufferPtr() ||
        oled.getBufferTileWidth() != 16 || oled.getBufferTileHeight() != 8) return false;
    if (!software) {
      lcdbus::WireBus bus;
      return init ? gm12864::initialize(bus) : gm12864::frame(bus, oled.getBufferPtr());
    }
    if (init && !powergate::switchOn()) return false;
    lcdbus::ScopedPins pins;
    if (!pins.active()) return false;
    gm12864::SoftwareBus<lcdbus::ScopedPins> bus(pins);
    const bool ok = init ? gm12864::initialize(bus) : gm12864::frame(bus, oled.getBufferPtr());
    softAcks = bus.addressAcks();
    return ok;
  }
  bool initializeSoft() {
    gm = true;
    oled.enableUTF8Print();
    return gmTransfer(true, true);
  }
  bool initialize(uint8_t address) {
    gm = address == gm12864::Address;
    if (gm) {
      oled.enableUTF8Print();
      return gmTransfer(false, true);
    }
    // Preserve the previous U8g2 path for a confirmed 0x3e module.
    oled.setI2CAddress(address<<1);
    oled.setBusClock(100000);
    if (!oled.begin()) return false;
    oled.enableUTF8Print();
    return true;
  }
} lcdBackend;
lcdpower::Controller<LcdBackend> displayPower(lcdBackend, LCD_RETRY_MS);
lcdpower::State lastAttempt = lcdpower::State::Idle;
bool ensureLcd() {
  // A shutdown message may reuse a ready display, but must not start a wake.
  const auto previous = displayPower.state();
  if (!powergate::switchOn() && (!backlight::on() ||
      (previous != lcdpower::State::Ready && previous != lcdpower::State::SoftReady))) return false;
  const bool ready = displayPower.ensureOn();
  lastAttempt = displayPower.state();
  if (!ready && lastAttempt != lcdpower::State::Settling)
    sensors::displayTransfer(false, false);
  return ready;
}
bool g_displayOk = false;
bool g_screenOn = false;
// A slider ON while USB keeps the CPU alive can request a splash during POR.
char g_pendingSplash[64]{};
screeninput::Controls g_controls(SCREEN_ON_MS, BTN_DEBOUNCE_MS, BTN_LONG_MS);
uint8_t g_page = 0;
constexpr uint8_t HIKE_PAGE = 4;
constexpr uint8_t TRACK_PAGE = 5;
constexpr uint8_t COMPASS_PAGE = 6;
compasspage::View g_compassFrame;
uint32_t g_compassDrawAt = 0;

void openCompass() {
  g_page = COMPASS_PAGE;
  compassusb::openPage(measurementsPaused());
  g_controls.show(millis());
  draw();
}

hike::Menu g_hikeMenu;
uint32_t g_menuRevision=0;
bool g_hikeError=false;
bool g_shutdown=false,g_finishOnShutdown=true;

// ---- Звук и свет: шаги «вкл мс, выкл мс, цвет» ----
struct Step {
  uint16_t onMs, offMs;
  uint8_t r, g, b;
  uint16_t hz;
  constexpr Step(uint16_t on, uint16_t off, uint8_t red, uint8_t green, uint8_t blue,
                 uint16_t frequency = BUZZER_TONE_HZ)
      : onMs(on), offMs(off), r(red), g(green), b(blue), hz(frequency) {}
};
const Step* g_pattern = nullptr;
uint8_t g_patLen = 0, g_patIdx = 0;
bool g_patOn = false;
uint32_t g_patAt = 0;

const Step P_MARK[] = {{80, 0, 0, 0, 40}};
const Step P_CLAP[] = {{400, 0, 255, 255, 255}};
const Step P_FIX[] = {{60, 80, 0, 40, 0}, {60, 0, 0, 40, 0}};
const Step P_SPOOF[] = {{120, 120, 60, 0, 0}, {120, 120, 60, 0, 0}, {120, 0, 60, 0, 0}};
const Step P_BATT[] = {{500, 300, 60, 30, 0}, {500, 0, 60, 30, 0}};
const Step P_FIND[] = {{200, 300, 40, 0, 40}, {200, 300, 40, 0, 40}, {200, 300, 40, 0, 40},
                       {200, 300, 40, 0, 40}, {200, 300, 40, 0, 40}, {200, 300, 40, 0, 40},
                       {200, 300, 40, 0, 40}, {200, 300, 40, 0, 40}, {200, 300, 40, 0, 40}, {200, 0, 40, 0, 40}};
const Step P_WINDOW[] = {{60, 100, 0, 0, 50}, {60, 0, 0, 0, 50}};
const Step P_ACHIEVEMENT[] = {{60, 60, 0, 15, 25, 1568}, {80, 60, 0, 25, 35, 1976}, {120, 0, 0, 30, 40, 2350}};

void buzzer(bool on, uint16_t hz = BUZZER_TONE_HZ) {
#if BUZZER_ACTIVE
  digitalWrite(PIN_BUZZER, on ? HIGH : LOW);
#else
  ledcWriteTone(0, on ? hz : 0);
#endif
}

void led(uint8_t r, uint8_t g, uint8_t b) { neopixelWrite(PIN_RGB, r, g, b); }

void tickPattern() {
  if (!g_pattern) return;
  uint32_t now = millis();
  const Step& s = g_pattern[g_patIdx];
  if (g_patOn && now - g_patAt >= s.onMs) {
    buzzer(false);
    led(0, 0, 0);
    g_patOn = false;
    g_patAt = now;
  } else if (!g_patOn && now - g_patAt >= s.offMs) {
    if (++g_patIdx >= g_patLen) {
      g_pattern = nullptr;
      return;
    }
    const Step& n = g_pattern[g_patIdx];
    buzzer(true, n.hz);
    led(n.r, n.g, n.b);
    g_patOn = true;
    g_patAt = now;
  }
}

// ---- Экран ----
void fmtLocalTime(uint32_t utc, char* out, size_t cap) {
  uint32_t t = utc + S.tzMin * 60;
  snprintf(out, cap, "%02lu:%02lu", (t / 3600) % 24, (t / 60) % 60);
}

void drawHeader(const char* title) {
  char tm[8];
  fmtLocalTime(N.now, tm, sizeof(tm));
  oled.setFont(u8g2_font_6x13_t_cyrillic);
  oled.drawUTF8(0, 10, tm);
  oled.drawUTF8(40, 10, title);
  char batt[8];
  if (N.pwr.batteryKnown()) snprintf(batt, sizeof(batt), "%u%%", N.pwr.pct);
  else snprintf(batt, sizeof(batt), "—");
  oled.drawUTF8(128 - oled.getUTF8Width(batt), 10, batt);
  oled.drawHLine(0, 13, 128);
}

void drawPage1() {
  drawHeader(P.recording ? "запись" : "пауза");
  oled.setFont(u8g2_font_logisoso24_tn);
  char t[12];
  if (isnan(N.env.tempCorr)) snprintf(t, sizeof(t), "--");
  else snprintf(t, sizeof(t), "%.1f", N.env.tempCorr);
  oled.drawStr(0, 44, t);
  int w = oled.getStrWidth(t);
  oled.setFont(u8g2_font_6x13_t_cyrillic);
  oled.drawUTF8(w + 2, 26, "°C");
  char g[32];
  if (N.spoof) snprintf(g, sizeof(g), "ПОДМЕНА GPS!");
  else if (N.recovering) snprintf(g, sizeof(g), "GPS: не подтверждён");
  else if (!N.gpsOn) snprintf(g, sizeof(g), "GPS выкл (стоянка)");
  else if (!N.fix) snprintf(g, sizeof(g), "GPS: поиск, %u сп.", N.satsView);
  else snprintf(g, sizeof(g), "GPS: %u сп. HDOP %.1f", N.satsUsed, N.hdop);
  oled.drawUTF8(0, 62, g);
}

void drawPage2() {
  drawHeader("погода");
  char l[32];
  oled.setFont(u8g2_font_6x13_t_cyrillic);
  snprintf(l, sizeof(l), "Давл. %.0f гПа", N.env.pressHpa);
  oled.drawUTF8(0, 28, l);
  if (isnan(N.trend3h)) snprintf(l, sizeof(l), "Тренд: копим данные");
  else snprintf(l, sizeof(l), "За 3 ч: %+.1f%s", N.trend3h, N.trend3h <= -3 ? " ненаст." : "");
  oled.drawUTF8(0, 41, l);
  if (!P.altitudeEnabled)
    snprintf(l, sizeof(l), "Выс. %.0f м  Вл. %.0f%%", N.env.altBaro, N.env.hum);
  else if (isfinite(P.altitudeEstimate.relativeM))
    snprintf(l, sizeof(l), "От ст. %+.0f м Вл. %.0f%%", P.altitudeEstimate.relativeM, N.env.hum);
  else
    snprintf(l, sizeof(l), "От ст. -- м  Вл. %.0f%%", N.env.hum);
  oled.drawUTF8(0, 54, l);
}

void drawPage3() {
  drawHeader("путь");
  char l[32], tm[8];
  oled.setFont(u8g2_font_6x13_t_cyrillic);
  if (N.sunsetUtc) {
    fmtLocalTime(N.sunsetUtc, tm, sizeof(tm));
    int32_t d = (int32_t)N.sunsetUtc - (int32_t)N.now;
    uint32_t a = d < 0 ? -d : d;
    snprintf(l, sizeof(l), "Закат %s %s%lu:%02lu", tm, d < 0 ? "+" : "-", a / 3600, (a / 60) % 60);
  } else {
    snprintf(l, sizeof(l), "Закат: нет координат");
  }
  oled.drawUTF8(0, 28, l);
  snprintf(l, sizeof(l), "Пройдено %.2f км", P.distM / 1000.0);
  oled.drawUTF8(0, 41, l);
  snprintf(l, sizeof(l), "Шагов %lu", (unsigned long)P.stepDet.count());
  oled.drawUTF8(0, 54, l);
}

void drawPage4() {
  drawHeader("проверка");
  proto::Check c[proto::MAX_CHECKS];
  uint8_t n = buildChecks(c);
  static const char* names[] = {"", "Экр", "INA", "MPU", "Комп", "BME", "SD", "GPS", "АКБ", "Часы", "Нав"};
  oled.setFont(u8g2_font_6x13_t_cyrillic);
  for (uint8_t i = 0; i < n; i++) {
    char l[16];
    const char* mark = c[i].level == 0 ? "+" : (c[i].level == 1 ? "!" : "x");
    snprintf(l, sizeof(l), "%s%s", mark, c[i].id < 11 ? names[c[i].id] : "?");
    oled.drawUTF8((i % 3) * 43, 23 + (i / 3) * (n > 9 ? 10 : 13), l);
  }
}

void drawTrack() {
  drawHeader("трек");
  const auto& track = navigationTrack();
  const bool fresh = H.phase == hike::ACTIVE && P.recording && N.fix && N.src == 1 &&
      N.haveLat && !N.spoof && !N.recovering && gps::fixFresh();
  navigation::Coordinate current{};
  if (fresh) {
    current = {int32_t(lround(N.lat * 1e7)), int32_t(lround(N.lon * 1e7))};
  }
  const auto* target = navigationTarget();
  if (track.size() || fresh) {
    const auto origin = fresh ? current : (track.end() - 1)->position;
    const double lonFactor = cos(origin.lat7 / 1e7 * M_PI / 180);
    const auto east = [&](navigation::Coordinate point) { return navigation::longitudeDelta(origin, point) * lonFactor; };
    const auto north = [&](navigation::Coordinate point) { return (double(point.lat7) - origin.lat7) / 1e7; };
    double westEdge = 0, eastEdge = 0, southEdge = 0, northEdge = 0;
    for (const auto& point : track) {
      const double x = east(point.position), y = north(point.position);
      westEdge = fmin(westEdge, x); eastEdge = fmax(eastEdge, x);
      southEdge = fmin(southEdge, y); northEdge = fmax(northEdge, y);
    }
    const double scale = fmin(76 / fmax(eastEdge - westEdge, .00002),
                              38 / fmax(northEdge - southEdge, .00002));
    const auto xPixel = [&](navigation::Coordinate p) { return 47 + lround((east(p) - (westEdge + eastEdge) / 2) * scale); };
    const auto yPixel = [&](navigation::Coordinate p) { return 42 - lround((north(p) - (southEdge + northEdge) / 2) * scale); };
    for (const auto* point = track.begin(); point != track.end(); ++point) {
      const auto x = xPixel(point->position), y = yPixel(point->position);
      if (point->startsSegment) oled.drawPixel(x, y);
      else oled.drawLine(xPixel((point - 1)->position), yPixel((point - 1)->position), x, y);
    }
    if (fresh) oled.drawCircle(xPixel(current), yPixel(current), 3);
  } else {
    oled.drawUTF8(0, 40, "Нет трека");
  }
  oled.drawUTF8(0, 25, "С");
  oled.drawVLine(88, 17, 47);

  if (navigationTargetPrepared()) {
    oled.drawUTF8(91, 32, "Цель");
    oled.drawUTF8(91, 47, "задана");
  } else if (!target) {
    oled.drawUTF8(91, 32, "Цели");
    oled.drawUTF8(91, 47, "нет");
  } else if (!fresh) {
    oled.drawStr(96, 32, "GPS");
    oled.drawUTF8(91, 47, "жду");
  } else {
    const auto direct = navigation::direction(current, *target);
    if (direct.meters < 1) {
      oled.drawUTF8(91, 33, "Цель");
      oled.drawUTF8(91, 49, "рядом");
      return;
    }
    const auto ray = [&](double degrees, int length) {
      const double rad = degrees * M_PI / 180;
      return std::pair<int, int>{lround(sin(rad) * length), -lround(cos(rad) * length)};
    };
    const auto tip = ray(direct.degrees, 9);
    const auto left = ray(direct.degrees - 150, 6), right = ray(direct.degrees + 150, 6);
    const int tx = 108 + tip.first, ty = 28 + tip.second;
    oled.drawLine(108 - tip.first, 28 - tip.second, tx, ty);
    oled.drawLine(tx, ty, tx + left.first, ty + left.second);
    oled.drawLine(tx, ty, tx + right.first, ty + right.second);
    char label[16];
    snprintf(label, sizeof(label), "%03d", int(lround(direct.degrees)) % 360);
    oled.drawStr(91, 50, label);
    oled.drawCircle(112, 42, 1);
    if (direct.meters < 999.5) snprintf(label, sizeof(label), "%ld м", lround(direct.meters));
    else if (direct.meters < 10000) snprintf(label, sizeof(label), "%.1f км", direct.meters / 1000);
    else snprintf(label, sizeof(label), "%.0f км", direct.meters / 1000);
    oled.setFont(u8g2_font_5x8_t_cyrillic);
    oled.drawUTF8(128 - oled.getUTF8Width(label), 63, label);
  }
}

void drawHike() {
  const auto phase=static_cast<hike::Phase>(H.phase);
  drawHeader("поход");
  if(g_shutdown){
    const bool open=phase==hike::ACTIVE||phase==hike::RECOVERY;
    oled.drawUTF8(0,27,open?"Завершить поход?":"Выключить прибор?");
    oled.drawUTF8(0,41,open?(g_finishOnShutdown?"> Да":" > Нет, сохранить"):"B держать 1,5с");
    oled.drawUTF8(0,53,open?"A: да/нет B: 1,5с":"");
    oled.drawUTF8(0,64,"A долго: отмена");return;
  }
  const char* state=phase==hike::ACTIVE ? (P.recording ? "Идёт запись" : "Замеры на паузе") :
      (phase==hike::ENDED ? "Поход завершён" :
      (phase==hike::RECOVERY ? "Поход прерван" : (phase==hike::IDLE ? "Готов к походу" : "Ошибка хранения")));
  oled.drawUTF8(0,27,g_hikeError ? "Не сохранено!" : state);
  const auto action=g_hikeMenu.action(phase);
  const char* label=action==hike::Menu::COMPASS ? "Компас" :
      action==hike::Menu::TOGGLE_PAUSE ? (P.recording ? "Пауза замеров" : "Возобновить") :
      action==5 ? "Выключить прибор" : action==hike::START ? "Начать поход" : (action==hike::FINISH ? "Завершить поход" :
      (action==hike::RESUME ? "Продолжить поход" : (action==4 ? "Подключить телефон" : "Показать данные")));
  oled.drawUTF8(0,41,label);
  oled.drawUTF8(0,53,g_hikeMenu.confirming ? "B держать 1,5с" : "A: выбор  B: OK");
  oled.drawUTF8(0,64,g_hikeMenu.confirming ? "A: отмена" : "");
}

}  // namespace

void begin(bool coldBoot, int wakePin) {
  pinMode(PIN_BTN_A, INPUT_PULLUP);
  pinMode(PIN_BTN_B, INPUT_PULLUP);
#if BUZZER_ACTIVE
  pinMode(PIN_BUZZER, OUTPUT);
  digitalWrite(PIN_BUZZER, LOW);
#else
  ledcSetup(0, BUZZER_TONE_HZ, 8);
  ledcAttachPin(PIN_BUZZER, 0);
#endif
  led(0, 0, 0);  // встроенный WS2812 гасим сразу: он и выключенный ест ток — проверить замером
  // Display is expected on V2 even if a boot-time probe was deliberately
  // skipped (timer/motion wake), or a previous power-on attempt failed.
  g_displayOk = false;
  g_controls.begin(millis(), true, wakePin == PIN_BTN_A ? Button::A_SHORT :
                   (wakePin == PIN_BTN_B ? Button::B_SHORT : Button::NONE));
  if (coldBoot) g_controls.show(millis());
  g_screenOn = g_controls.active();
  g_page=H.phase==hike::ACTIVE ? 0 : HIKE_PAGE;
  g_menuRevision=H.revision;
  if (g_screenOn) draw();
  else displayPower.off();
  (void)coldBoot;
}

Button poll(bool actionsBlocked) {
  tickPattern();
  if (g_screenOn && g_displayOk && g_page==COMPASS_PAGE && compassusb::pageCalibrating())
    g_controls.show(millis()); // bounded by the three-minute calibration timeout
  if (g_menuRevision!=H.revision) {
    g_hikeMenu.reset(); g_shutdown=false; g_menuRevision=H.revision; g_hikeError=false;
  }
  const Button event = g_controls.poll(digitalRead(PIN_BTN_A) == LOW,
                                       digitalRead(PIN_BTN_B) == LOW, millis(), actionsBlocked);
  if (g_screenOn != g_controls.active()) {
    g_screenOn = g_controls.active();
    if (!g_screenOn) {
      compassusb::closePage();
      g_pendingSplash[0] = 0;
      g_displayOk = false;
      displayPower.off();
    }
    g_hikeMenu.reset(); g_shutdown=false; g_hikeError=false;
    if (g_screenOn) { g_page = H.phase==hike::ACTIVE ? 0 : HIKE_PAGE; draw(); }
  } else if (g_screenOn && displayPower.probeDue()) {
    draw(); // Retry without waiting for the 1 Hz redraw or blocking the loop.
  }
  return event;
}

bool anyHeld() { return g_controls.held(); }
uint8_t buttonMask() { return g_controls.downMask(); }
bool buttonPressed() { return g_controls.pressed(); }

Button hikeButton(Button e) {
  if (g_screenOn && g_page==COMPASS_PAGE) {
    using compasspage::Action;
    if (!g_displayOk) return Button::NONE;
    const auto action=g_compassFrame.action(e);
    if (action==Action::Next) nextPage();
    else if (action==Action::Menu) {
      compassusb::closePage();
      g_page=HIKE_PAGE; g_hikeMenu.reset(); g_shutdown=false; g_hikeError=false;
      draw();
    } else if (action!=Action::None) {
      compassusb::pageAction(action, measurementsPaused());
      draw();
    }
    return Button::NONE; // never emit a mark, clap or hike command here
  }
  if (g_displayOk && g_screenOn && g_page!=HIKE_PAGE && e==Button::B_LONG) {
    g_page=HIKE_PAGE; g_hikeMenu.reset(); g_shutdown=false; g_hikeError=false; draw(); return Button::NONE;
  }
  if (g_page!=HIKE_PAGE || !g_displayOk || !g_screenOn) return e;
  const auto phase=static_cast<hike::Phase>(H.phase);
  g_hikeMenu.powerAvailable=powergate::available()&&!powergate::sliderProfile()&&phase!=hike::ERROR;
  if(g_shutdown){
    if(e==Button::A_LONG)g_shutdown=false;
    if(e==Button::A_SHORT)g_finishOnShutdown=!g_finishOnShutdown;
    if(e==Button::B_LONG){g_shutdown=false;return g_finishOnShutdown?Button::POWER_FINISH:Button::POWER_OPEN;}
    if(e!=Button::NONE)draw();return Button::NONE;
  }
  if (!g_hikeMenu.confirming && e==Button::B_SHORT) {
    auto action=g_hikeMenu.action(phase);
    if (action==hike::Menu::COMPASS) { openCompass(); return Button::NONE; }
    if (action==5){g_shutdown=true;g_finishOnShutdown=true;draw();return Button::NONE;}
    if (action==0) { g_page=0; draw(); return Button::NONE; }
    if (action==4) { draw(); return Button::PAIR; }
  }
  auto result=g_hikeMenu.input(e,phase);
  if (e!=Button::NONE) { g_hikeError=false; draw(); }
  return result;
}

void hikeResult(bool ok) { g_hikeError=!ok; g_hikeMenu.reset(); g_menuRevision=H.revision; draw(); }

void play(Sound s) {
  switch (s) {
    case Sound::MARK: g_pattern = P_MARK; g_patLen = 1; break;
    case Sound::CLAP: g_pattern = P_CLAP; g_patLen = 1; break;
    case Sound::FIX: g_pattern = P_FIX; g_patLen = 2; break;
    case Sound::ALERT_SPOOF: g_pattern = P_SPOOF; g_patLen = 3; break;
    case Sound::ALERT_BATT: g_pattern = P_BATT; g_patLen = 2; break;
    case Sound::FIND: g_pattern = P_FIND; g_patLen = 10; break;
    case Sound::WINDOW: g_pattern = P_WINDOW; g_patLen = 2; break;
    case Sound::ACHIEVEMENT: g_pattern = P_ACHIEVEMENT; g_patLen = 3; break;
  }
  g_patIdx = 0;
  const Step& st = g_pattern[0];
  buzzer(true, st.hz);
  led(st.r, st.g, st.b);
  g_patOn = true;
  g_patAt = millis();
}

bool busy() { return g_pattern != nullptr; }

void screenOn() {
  if (!g_screenOn) {
    g_page = H.phase==hike::ACTIVE ? 0 : HIKE_PAGE;
  }
  g_screenOn = true;
  g_controls.show(millis());
  draw();
}

void nextPage() {
  if (!g_screenOn) {
    screenOn();
    return;
  }
  switch (g_page) {
    case 0: openCompass(); return;
    case COMPASS_PAGE: compassusb::closePage(); g_page = 1; break;
    case 2: g_page = TRACK_PAGE; break;
    case TRACK_PAGE: g_page = 3; break;
    case HIKE_PAGE: g_page = 0; break;
    default: ++g_page; break;
  }
  g_controls.show(millis());
  draw();
}

bool screenActive() { return g_screenOn; }

uint8_t lcdAttempts() { return displayPower.attempts(); }
uint32_t lcdFrames() { return lcdAttempts() ? lcdBackend.frames : 0; }
uint16_t lcdSoftAcks() { return lcdAttempts() ? lcdBackend.softAcks : 0; }

const char* lastLcdResult() {
  switch (lastAttempt) {
    case lcdpower::State::Settling: return "SETTLING";
    case lcdpower::State::Ready: return "INIT_OK";
    case lcdpower::State::SoftReady: return "SOFT_OK";
    case lcdpower::State::TxFailed: return "TX_ERROR";
    case lcdpower::State::GateFailed: return "GATE_ERROR";
    case lcdpower::State::NoAddress: return "NO_UNIQUE_ADDR";
    case lcdpower::State::InitFailed: return "INIT_ERROR";
    default: return "NOT_TESTED";
  }
}

void refreshCompass() {
  if (g_screenOn && g_displayOk && g_page==COMPASS_PAGE &&
      !compassusb::pageCalibrating())
    draw(true);
}

void draw(bool periodic) {
  if (!g_screenOn) return;
  if (periodic && g_page==COMPASS_PAGE && millis()-g_compassDrawAt < 400) return;
  if (!ensureLcd()) { g_displayOk = false; compassusb::closePage(); return; }
  const bool software = displayPower.state() == lcdpower::State::SoftReady;
  if (g_page==COMPASS_PAGE && !g_pendingSplash[0]) {
    g_compassDrawAt = millis();
    const auto next = compassusb::pageView(measurementsPaused());
    // A full GM12864 software frame ties up the shared bus. Leave static
    // readings on the LCD and give buttons and sensors that time instead.
    if (periodic && g_displayOk && next.state != compasspage::State::Collecting &&
        next.state == g_compassFrame.state && next.degrees == g_compassFrame.degrees &&
        next.saved == g_compassFrame.saved) return;
    g_compassFrame = next;
  }
  oled.clearBuffer();
  if (g_pendingSplash[0]) {
    oled.setFont(u8g2_font_10x20_t_cyrillic);
    oled.drawUTF8(14, 28, "vabuGEOde");
    oled.setFont(u8g2_font_6x13_t_cyrillic);
    oled.drawUTF8(0, 52, g_pendingSplash);
    g_pendingSplash[0] = 0;
  } else switch (g_page) {
    case 0: drawPage1(); break;
    case 1: drawPage2(); break;
    case 2: drawPage3(); break;
    case 3: drawPage4(); break;
    case HIKE_PAGE: drawHike(); break;
    case TRACK_PAGE: drawTrack(); break;
    case COMPASS_PAGE: compasslcd::draw(oled,g_compassFrame); break;
  }
  if (lcdBackend.gm) {
    if (!lcdBackend.gmTransfer(software, false)) {
      sensors::displayTransfer(false, software);
      g_displayOk = false;
      compassusb::closePage();
      displayPower.txFailed();
      lastAttempt = displayPower.state();
      return;
    }
    ++lcdBackend.frames;
  } else {
    oled.sendBuffer();
  }
  sensors::displayTransfer(true, software);
  g_displayOk = true;
}

void splash(const char* line2) {
  if (g_page==COMPASS_PAGE) {
    compassusb::closePage();
    g_page=H.phase==hike::ACTIVE ? 0 : HIKE_PAGE;
  }
  // Copy the text because the actual frame may follow the delayed probe.
  strlcpy(g_pendingSplash, line2, sizeof(g_pendingSplash));
  g_screenOn = true;
  g_controls.show(millis());
  draw();
}

void sleep() {
  compassusb::closePage();
  g_pendingSplash[0] = 0;
  displayPower.off(); // No I2C calls to LCD after the supply is removed.
  backlight::sleep(); // Retain HIGH through deep sleep/reset.
  buzzer(false);
  led(0, 0, 0);
  g_pattern = nullptr;
  g_screenOn = false;
  g_controls.hide();
}

}  // namespace ui
