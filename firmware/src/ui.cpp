#include "ui.h"

#include <Arduino.h>
#include <soc/esp32s3/rtc.h>
#include <esp_timer.h>
#include <string.h>
#include <U8g2lib.h>


#include "app.h"
#include "backlight.h"
#include "lcd_power.h"
#include "lcd_bus.h"
#include "compass_lcd.h"
#include "compass_usb.h"
#include "config.h"
#include "device_lcd.h"
#include "pins.h"
#include "power.h"
#include "radio.h"
#include "hike_menu.h"
#include "screen_return.h"
#include "options_lcd.h"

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
using hike::Page;
hike::Menu g_menu;
options::Editor editor;
RTC_DATA_ATTR hike::ScreenReturn bookmark;
uint64_t rtcMs() { return esp_rtc_get_time_us()/1000; }

void openPageSensors() {
  if (g_menu.navigationPage()) (void)navigationTrack();
  if (g_menu.page==Page::Compass || (g_menu.navigationPage() && H.phase==hike::ACTIVE))
    compassusb::openPage(measurementsPaused());
}
uint32_t g_revision=0, g_phase=0, g_progressAt=0;
bool g_recording=false, g_splashVisible=false;
compasspage::View g_compassFrame;
uint32_t g_compassDrawAt=0;

void resetMenu() {
  editor.cancel();
  if (g_menu.usesCompass()) compassusb::closePage();
  g_menu.home();
  if (H.phase==hike::RECOVERY) g_menu.page=Page::Hike;
  g_menu.powerAvailable=powergate::available() && !powergate::sliderProfile();
  g_revision=H.revision;
  g_phase=H.phase;
  g_recording=P.recording;
}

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

bool audiblePattern() {
  return options::audible(S.sound,g_pattern==P_BATT || g_pattern==P_SPOOF,g_pattern==P_FIND);
}

void buzzer(bool on, uint16_t hz = BUZZER_TONE_HZ) {
  if (on && !audiblePattern()) on=false;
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
  g_controls.setTimeout(S.screenS*1000u);
  g_controls.begin(millis(), true, wakePin == PIN_BTN_A ? Button::A_SHORT :
                   (wakePin == PIN_BTN_B ? Button::B_SHORT : Button::NONE));
  if (coldBoot) g_controls.show(millis());
  g_screenOn = g_controls.active();
  resetMenu();
  if (coldBoot) bookmark.clear();
  else if (g_screenOn && powergate::switchOn()) {
    // EXT1 wakes the CPU at button-down. Exclude startup and LCD settling
    // from the ten seconds. Timer/motion wake must not consume the bookmark.
    const uint64_t now=rtcMs(), bootMs=uint64_t(esp_timer_get_time())/1000;
    bookmark.take(now>=bootMs ? now-bootMs : 0,g_menu,H,P.recording,navigationTarget()!=nullptr);
  }
  if (g_screenOn) draw();
  else displayPower.off();
}

Button poll(bool actionsBlocked) {
  tickPattern();
  if (g_screenOn && g_displayOk && g_menu.page==Page::Compass && compassusb::pageCalibrating())
    g_controls.show(millis()); // bounded by the three-minute calibration timeout
  // BLE may change pause without a new hike revision. Drop the entire pending
  // gesture so an old "resume" can never pause a newly resumed recording.
  const bool changed = g_revision!=H.revision || g_phase!=H.phase || g_recording!=P.recording;
  // Do not leave a frozen navigation arrow on screen during an exclusive operation.
  if (changed || actionsBlocked) bookmark.clear();
  if (changed || (actionsBlocked && (g_menu.navigationPage() || g_menu.page==Page::Settings))) {
    resetMenu();
    if (g_screenOn && g_displayOk) draw();
  }
  const uint32_t now=millis();
  const bool starting=g_screenOn && (!g_displayOk || g_splashVisible);
  const Button event = g_controls.poll(digitalRead(PIN_BTN_A)==LOW,
                                       digitalRead(PIN_BTN_B)==LOW, now,
                                       actionsBlocked || changed || starting);
  if (g_screenOn != g_controls.active()) {
    g_screenOn=g_controls.active();
    if (g_screenOn) {
      resetMenu();
      const uint64_t at=rtcMs(),delayMs=g_controls.wakeDelay(now);
      bookmark.take(at>=delayMs ? at-delayMs : 0,g_menu,H,P.recording,navigationTarget()!=nullptr);
      draw();
    } else {
      const bool remember=g_displayOk && !actionsBlocked && !g_splashVisible &&
                          !g_pendingSplash[0] && !compassusb::pageCalibrating();
      // Put the magnetometer in standby before turning off the LCD rail
      // on their shared I2C bus.
      const auto previousPage=g_menu;
      resetMenu();
      displayPower.off();
      if (remember) bookmark.remember(rtcMs(),previousPage,H,P.recording);
      else bookmark.clear();
      g_pendingSplash[0]=0;
      g_displayOk=false;
    }
  } else if (g_screenOn && displayPower.probeDue()) {
    draw();
  } else if (g_screenOn && g_displayOk && g_menu.confirming() && event==Button::NONE &&
             g_controls.lowerHeldMs(now) && now-g_progressAt>=250) {
    draw(); // bound the extra transfers on the shared bus
  }
  return event;
}

bool anyHeld() { return g_controls.held(); }
uint8_t buttonMask() { return g_controls.downMask(); }
bool buttonPressed() { return g_controls.pressed(); }

Button menuButton(Button e) {
  if (!g_screenOn || !g_displayOk || g_splashVisible || e==Button::NONE) return Button::NONE;
  const Page page=g_menu.page;
  const auto phase=static_cast<hike::Phase>(H.phase);
  if (page==Page::Settings) {
    using options::Action;
    switch (editor.input(e,g_menu.selected,S)) {
      case Action::Save: {
        const auto item=options::Item(g_menu.selected);
        editor.result(saveDeviceOption(item,editor.value));
        g_controls.setTimeout(S.screenS*1000u);
        if (g_pattern && !audiblePattern()) buzzer(false);
        break;
      }
      case Action::Exit: g_menu.menu(phase); break;
      case Action::Home: g_menu.home(); break;
      default: break;
    }
    draw();
    return Button::NONE;
  }
  if (page==Page::Compass && e!=Button::A_LONG) {
    using compasspage::Action;
    const auto action=g_compassFrame.action(e);
    if (action==Action::Menu) {
      compassusb::closePage();
      g_menu.menu(phase);
    } else if (action!=Action::None) compassusb::pageAction(action,measurementsPaused());
    draw();
    return Button::NONE;
  }
  if (page==Page::Phone && e==Button::B_SHORT &&
      (radio::connected() || radio::pairingOpen())) {
    g_menu.home(); draw(); return Button::NONE;
  }
  const bool usedCompass=g_menu.usesCompass();
  const Button command=g_menu.input(e,phase);
  if (usedCompass && !g_menu.usesCompass()) compassusb::closePage();
  if (!usedCompass && g_menu.usesCompass()) openPageSensors();
  if (g_menu.page==Page::Settings) editor.cancel();
  if (command==Button::NONE) draw();
  return command;
}

void hikeResult(bool ok) {
  resetMenu();
  if (!ok) g_menu.page=Page::Failed;
  draw();
}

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
  if (!g_screenOn) { bookmark.clear(); resetMenu(); }
  g_screenOn = true;
  g_controls.show(millis());
  draw();
}

bool screenActive() { return g_screenOn; }
bool navigationVisible() {
  return g_screenOn && g_displayOk && !g_splashVisible && g_menu.navigationPage();
}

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
  if (g_screenOn && g_displayOk && g_menu.usesCompass() &&
      !compassusb::pageCalibrating())
    draw(true);
}

void draw(bool periodic) {
  if (!g_screenOn) return;
  if (periodic && g_menu.usesCompass() && millis()-g_compassDrawAt < 400) return;
  if (!ensureLcd()) { g_displayOk = false; compassusb::closePage(); return; }
  // Restore live readings only once the shared bus is ready after wake.
  if (!g_displayOk && g_menu.usesCompass()) openPageSensors();
  const bool software = displayPower.state() == lcdpower::State::SoftReady;
  if (g_menu.page==Page::Compass && !g_pendingSplash[0]) {
    g_compassDrawAt = millis();
    const auto next = compassusb::pageView(measurementsPaused());
    // A full GM12864 software frame ties up the shared bus. Leave static
    // readings on the LCD and give buttons and sensors that time instead.
    if (periodic && g_displayOk && next.state != compasspage::State::Collecting &&
        next.state == g_compassFrame.state && next.degrees == g_compassFrame.degrees &&
        next.saved == g_compassFrame.saved) return;
    g_compassFrame = next;
  }
  if (periodic && g_displayOk && !g_splashVisible && (g_menu.list() || g_menu.confirming())) return;
  const bool firstFrame=!g_displayOk || g_splashVisible;
  // Compare the actual pixels, including GPS validity and the next key label.
  static uint8_t previous[128*64/8];
  const bool compare=periodic && !firstFrame && (g_menu.navigationPage() || g_menu.page==Page::Settings) && !g_pendingSplash[0];
  if (compare) memcpy(previous,oled.getBufferPtr(),sizeof(previous));
  oled.clearBuffer();
  g_splashVisible=g_pendingSplash[0]!=0;
  if (g_splashVisible) {
    panel::splash(oled,g_pendingSplash);
    g_pendingSplash[0]=0;
  } else if (g_menu.page==Page::Compass) compasslcd::draw(oled,g_compassFrame);
  else if (g_menu.page==Page::Settings) {
    optionslcd::draw(oled,g_menu.selected,editor,S);
  } else {
    g_progressAt=millis();
    if (g_menu.navigationPage()) {
      g_compassDrawAt=g_progressAt;
      g_menu.hasTarget=navigationTarget()!=nullptr;
    }
    panel::draw(oled,g_menu,g_controls.lowerHeldMs(g_progressAt));
  }
  if (compare && !memcmp(previous,oled.getBufferPtr(),sizeof(previous))) return;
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
  if (firstFrame && (digitalRead(PIN_BTN_A)==LOW || digitalRead(PIN_BTN_B)==LOW))
    g_controls.waitForRelease();
}

void splash(const char* line2) {
  bookmark.clear();
  resetMenu();
  // Copy the text because the actual frame may follow the delayed probe.
  strlcpy(g_pendingSplash, line2, sizeof(g_pendingSplash));
  g_screenOn = true;
  g_controls.show(millis());
  draw();
}

void sleep() {
  if (g_screenOn) bookmark.clear();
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
