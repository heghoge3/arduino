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
#include "i2c_guard.h"
#include "compass_lcd.h"
#include "compass_usb.h"
#include "config.h"
#include "device_lcd.h"
#ifdef V2_START_GUARD
#include "guard_lcd.h"
#endif
#include "pins.h"
#include "power.h"
#include "radio.h"
#include "hike_menu.h"
#include "screen_return.h"
#include "options_lcd.h"
#include "motion_lcd.h"
#include "sound_events.h"
#include "storage.h"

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
  bool gmTransfer(bool software, bool init, gm12864::BeforePage beforePage=nullptr,
                  const uint8_t* previous=nullptr) {
    if (i2cguard::blocked() || !settled() || !oled.getBufferPtr() ||
        oled.getBufferTileWidth() != 16 || oled.getBufferTileHeight() != 8) return false;
    if (!software) {
      lcdbus::WireBus bus;
      return init ? gm12864::initialize(bus) : gm12864::frame(bus, oled.getBufferPtr(), beforePage, previous);
    }
    if (init && !powergate::switchOn()) return false;
    lcdbus::ScopedPins pins;
    if (!pins.active()) return false;
    gm12864::SoftwareBus<lcdbus::ScopedPins> bus(pins);
    const bool ok = init ? gm12864::initialize(bus) : gm12864::frame(bus, oled.getBufferPtr(), beforePage, previous);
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
marks::Result g_markResult{};
options::Editor editor;
RTC_DATA_ATTR hike::ScreenReturn bookmark;
uint64_t rtcMs() { return esp_rtc_get_time_us()/1000; }

// One SD snapshot per visit to Return. A phone target change also
// requests a non-periodic draw and must not redirect the next key.
void loadReturnMarks() {
  g_menu.recent=H.phase==hike::ACTIVE ? storage::recentMarks(H.id) : marks::Recent{};
}

void openPageSensors() {
  if (g_menu.navigationPage()) (void)navigationTrack();
  if (g_menu.page==Page::Compass || (g_menu.navigationPage() && H.phase==hike::ACTIVE))
    compassusb::openPage(measurementsPaused());
}
uint32_t g_revision=0, g_phase=0, g_progressAt=0;
bool g_recording=false, g_splashVisible=false, g_progressVisible=false;
bool g_recordingChanged=false;
compasspage::View g_compassFrame;
uint32_t g_compassDrawAt=0;
uint32_t g_pairEpoch=0;

void resetMenu() {
  editor.cancel();
  if (g_menu.usesCompass()) compassusb::closePage();
  g_menu.home();
  if (H.phase==hike::RECOVERY) g_menu.page=Page::Hike;
  g_menu.powerAvailable=powergate::available() && !powergate::sliderProfile();
  g_revision=H.revision;
  g_phase=H.phase;
  g_recording=g_menu.recording=P.recording;
}

}  // namespace

void begin(bool coldBoot, int wakePin, bool motionResult, const char* bootTitle) {
  pinMode(PIN_BTN_A, INPUT_PULLUP);
  pinMode(PIN_BTN_B, INPUT_PULLUP);
  beginSound();
  // Display is expected on V2 even if a boot-time probe was deliberately
  // skipped (timer/motion wake), or a previous power-on attempt failed.
  g_displayOk = false;
  g_controls.setTimeout(S.screenS*1000u);
  g_controls.begin(millis(), true, wakePin == PIN_BTN_A ? Button::A_SHORT :
                   (wakePin == PIN_BTN_B ? Button::B_SHORT : Button::NONE));
  if (coldBoot) g_controls.show(millis());
  g_screenOn = g_controls.active();
  resetMenu();
  if (motionResult) { showMotionTest(); return; }
  if (coldBoot) bookmark.clear();
  else if (g_screenOn && powergate::switchOn()) {
    // EXT1 wakes the CPU at button-down. Exclude startup and LCD settling
    // from the ten seconds. Timer/motion wake must not consume the bookmark.
    const uint64_t now=rtcMs(), bootMs=uint64_t(esp_timer_get_time())/1000;
    bookmark.take(now>=bootMs ? now-bootMs : 0,g_menu,H,P.recording,navigationTargetPreview()!=nullptr);
  }
  // At this point the hike has not been recovered and the first readings
  // have not been taken. Do not send an interim home frame with a false pause.
  if (coldBoot && bootTitle) strlcpy(g_pendingSplash,bootTitle,sizeof(g_pendingSplash));
  if (g_screenOn) draw();
  else displayPower.off();
}

// One radio queue drain can pause and resume before the next button poll.
// Cancel old selections even when the final state matches the last frame.
void recordingChanged() {
  g_recordingChanged=true;
  bookmark.clear();
}

Button poll(bool actionsBlocked) {
  if (motionTestVisible() && sensors::trial().active()) g_controls.show(millis());
  if (g_screenOn && g_displayOk && g_menu.page==Page::Compass && compassusb::pageCalibrating())
    g_controls.show(millis()); // bounded by the three-minute calibration timeout
  // BLE may change pause without a new hike revision. Drop the entire pending
  // gesture so an old "resume" can never pause a newly resumed recording.
  const bool changed = g_recordingChanged || g_revision!=H.revision ||
                       g_phase!=H.phase || g_recording!=P.recording;
  g_recordingChanged=false;
  // The known phone can reconnect while B is held on "New phone?".
  // Even a connection that came and went during a frame disarms that hold.
  const bool pairChanged=g_menu.page==Page::Pair && (radio::connected() ||
      radio::pairingOpen() || radio::clientEpoch()!=g_pairEpoch);
  // Do not leave a frozen navigation arrow on screen during an exclusive operation.
  if (changed || actionsBlocked) bookmark.clear();
  // Clear stale bearings and confirmations. A diagnostic key test need
  // not interrupt a calibration. OTA stops its sensor separately.
  if (changed || (actionsBlocked && (g_menu.navigationPage() || g_menu.page==Page::Settings ||
      g_menu.confirming() || (g_menu.page==Page::Compass && !compassusb::pageCalibrating())))) {
    resetMenu();
    if (g_screenOn && g_displayOk) draw();
  } else if (pairChanged) {
    g_menu.page=Page::Phone;
    if (g_screenOn && g_displayOk) draw();
  }
  const uint32_t now=millis();
  const bool starting=g_screenOn && (!g_displayOk || g_splashVisible);
  const Button event = g_controls.poll(digitalRead(PIN_BTN_A)==LOW,
                                       digitalRead(PIN_BTN_B)==LOW, now,
                                       actionsBlocked || changed || pairChanged || starting);
  // A failed wake cannot produce a visible frame. Waiting for the idle
  // timeout here would let every retry key extend a black screen forever.
  if (g_screenOn && !g_displayOk && displayPower.failed()) g_controls.abortWake();
  if (g_screenOn != g_controls.active()) {
    g_screenOn=g_controls.active();
    if (g_screenOn) {
      resetMenu();
      const uint64_t at=rtcMs(),delayMs=g_controls.wakeDelay(now);
      bookmark.take(at>=delayMs ? at-delayMs : 0,g_menu,H,P.recording,navigationTargetPreview()!=nullptr);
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
  } else if (g_screenOn && g_displayOk && g_menu.confirming() && event==Button::NONE) {
    // A cancelled gesture has no menu event to clear its progress bar.
    // A chord cancels on the first raw sample, even if the upper key
    // never debounces. For an ordinary tap still wait for stable release.
    if ((g_controls.lowerHeldMs(now) && now-g_progressAt>=250) ||
        (g_progressVisible && (g_controls.suppressed() || g_controls.downMask()!=2))) draw();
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
    const auto before=editor;
    const auto row=g_menu.selected;
    switch (editor.input(e,g_menu.selected,S)) {
      case Action::Save: {
        const auto item=options::Item(g_menu.selected);
        const bool ok=saveDeviceOption(item,editor.value);
        editor.result(ok);
        g_controls.setTimeout(S.screenS*1000u);
        play(ok ? Sound::Save : Sound::Fail);
        break;
      }
      case Action::Exit: g_menu.menu(phase); play(Sound::Back); break;
      case Action::Home: g_menu.home(); play(Sound::Home); break;
      case Action::Stay: play(polimer_sounds::edit(before,editor,row!=g_menu.selected)); break;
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
      play(Sound::Back);
    } else if (action!=Action::None) {
      const auto result=compassusb::pageAction(action,measurementsPaused());
      if (result==compassusb::Result::Failed) play(Sound::Fail);
      if (result==compassusb::Result::Done)
        play(action==Action::Save ? Sound::Cal : action==Action::Cancel ? Sound::Back : Sound::Open);
    }
    draw();
    return Button::NONE;
  }
  if (page==Page::Phone && e==Button::B_SHORT) {
    g_pairEpoch=radio::clientEpoch();
    if (radio::connected() || radio::pairingOpen()) {
      g_menu.home(); play(Sound::Home); draw(); return Button::NONE;
    }
  }
  const bool usedCompass=g_menu.usesCompass();
  const auto before=g_menu;
  const Button command=g_menu.input(e,phase);
  play(polimer_sounds::navigation(before,g_menu,e,command));
  if (usedCompass && !g_menu.usesCompass()) compassusb::closePage();
  if (!usedCompass && g_menu.usesCompass()) openPageSensors();
  if (page!=Page::Return && g_menu.page==Page::Return) loadReturnMarks();
  if (g_menu.page==Page::Settings) editor.cancel();
  if (command==Button::NONE) draw();
  return command;
}

void hikeResult(bool ok) {
  resetMenu();
  if (!ok) g_menu.page=Page::Failed;
  draw();
}

void markResult(marks::Result result) {
  resetMenu();
  g_markResult=result;
  g_menu.page=Page::MarkResult;
  g_controls.show(millis());
  draw();
}

void screenOn() {
  if (!g_screenOn) { bookmark.clear(); resetMenu(); }
  g_screenOn = true;
  g_controls.show(millis());
  draw();
}

void showMotionTest() {
  bookmark.clear();
  g_menu.page=Page::Motion;
  g_controls.waitForRelease();
  g_controls.show(millis());
  g_screenOn=true;
  draw();
}
bool motionTestVisible() {
  return g_screenOn && g_displayOk && !g_splashVisible && g_menu.page==Page::Motion;
}
bool screenActive() { return g_screenOn; }
bool navigationVisible() {
  return g_screenOn && g_displayOk && !g_splashVisible && g_menu.navigationPage();
}

void targetChanged() {
  // Return and MarkRoute guide to their own points, not to the phone target.
  if (navigationVisible() && (g_menu.page==Page::Track || g_menu.page==Page::Target)) draw();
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
  // An unchanged software frame still occupies the shared bus for ~100 ms.
  // Keep a periodic refresh on the write-only path for screens that used to
  // be sent every second. Never suppress the first frame or a button action.
  static uint32_t lastFull=0;
  const bool refreshDue=software && uint32_t(millis()-lastFull)>=5000;
  const bool refresh=software && !g_menu.navigationPage() && g_menu.page!=Page::Settings &&
      refreshDue;
  const bool compare=periodic && !firstFrame && !refresh && !g_pendingSplash[0];
  oled.clearBuffer();
  g_progressVisible=false;
  g_splashVisible=g_pendingSplash[0]!=0;
  if (g_splashVisible) {
    panel::splash(oled,g_pendingSplash);
    g_pendingSplash[0]=0;
  } else if (g_menu.page==Page::Motion) motionlcd::draw(oled,sensors::trial(),sensors::motionHistory());
  else if (g_menu.page==Page::MarkResult) panel::markResult(oled,g_markResult);
  else if (g_menu.page==Page::Compass) compasslcd::draw(oled,g_compassFrame);
  else if (g_menu.page==Page::Settings) {
    optionslcd::draw(oled,g_menu.selected,editor,S);
  } else {
    g_progressAt=millis();
    if (g_menu.navigationPage()) {
      g_compassDrawAt=g_progressAt;
      g_menu.hasTarget=navigationTargetPreview()!=nullptr;
      // A bookmark restores the page, never a previous set of marks.
      if (g_menu.page==Page::Return && firstFrame) loadReturnMarks();
    }
    const auto heldMs=g_controls.lowerHeldMs(g_progressAt);
    g_progressVisible=g_menu.confirming() && heldMs;
    panel::draw(oled,g_menu,heldMs);
  }
  if (compare && !memcmp(previous,oled.getBufferPtr(),sizeof(previous))) return;
  // Pause is immediate. Ignore an A press started before its first row
  // (y=11) could be seen. No delay once the row is shown or when moving
  // the cursor within the already visible hike menu.
  static Page shownPage=Page::Home;
  gm12864::BeforePage beforePage=nullptr;
  if (!firstFrame && !g_splashVisible && shownPage!=Page::Hike &&
      g_menu.page==Page::Hike && !g_menu.selected && H.phase==hike::ACTIVE) {
    beforePage=[](uint8_t page) {
      if (page==1 && digitalRead(PIN_BTN_A)==LOW) g_controls.waitForRelease();
    };
  }
  // Only a periodic update of the same powered page can rely on RAM in
  // the LCD. Re-entry, rail changes, write failures and actions start full.
  const bool partial=lcdBackend.gm && compare && !refreshDue && !beforePage && shownPage==g_menu.page;
  if (lcdBackend.gm) {
    if (!lcdBackend.gmTransfer(software, false, beforePage, partial ? previous : nullptr)) {
      sensors::displayTransfer(false, software);
      g_displayOk = false;
      compassusb::closePage();
      displayPower.txFailed();
      lastAttempt = displayPower.state();
      return;
    }
    ++lcdBackend.frames;
  } else {
    if (beforePage) beforePage(1); // fallback driver sends the whole frame
    oled.sendBuffer();
  }
  shownPage=g_menu.page;
  // The drawing buffer is scratch space. Only a completed transfer is a
  // valid reference for skipping pixels on the next powered frame.
  memcpy(previous,oled.getBufferPtr(),sizeof(previous));
  if (!partial) lastFull=millis();
  sensors::displayTransfer(true, software);
  g_displayOk = true;
  if (firstFrame && (digitalRead(PIN_BTN_A)==LOW || digitalRead(PIN_BTN_B)==LOW))
    g_controls.waitForRelease();
}

#ifdef V2_START_GUARD
bool guardNotice(startguard::Phase phase, const startguard::Info* info) {
  if (!ensureLcd()) return false;
  oled.clearBuffer();
  if (info) panel::bootInfo(oled,*info);
  else panel::guardedStart(oled,phase);
  if (lcdBackend.gm)
    return lcdBackend.gmTransfer(displayPower.state()==lcdpower::State::SoftReady,false);
  oled.sendBuffer();
  return true;
}
void guardOff() { displayPower.off(); }
#endif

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
  stopSound();
  if (g_screenOn) bookmark.clear();
  compassusb::closePage();
  g_pendingSplash[0] = 0;
  displayPower.off(); // No I2C calls to LCD after the supply is removed.
  backlight::sleep(); // Retain HIGH through deep sleep/reset.
  g_screenOn = false;
  g_controls.hide();
}

}  // namespace ui
