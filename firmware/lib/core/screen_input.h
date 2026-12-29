#pragma once
#include <stdint.h>

namespace screeninput {

enum class Button : uint8_t { NONE, A_SHORT, A_LONG, B_SHORT, B_LONG, HIKE_START, HIKE_FINISH, HIKE_RESUME, PAIR, POWER_FINISH, POWER_OPEN, HIKE_PAUSE, MOTION_TEST, HIKE_MARK };

// No hardware dependencies: debounce, wake-only presses and inactivity use millis().
class Controls {
 public:
  Controls(uint32_t timeout, uint32_t debounce, uint32_t longPress)
      : timeout_(timeout), debounce_(debounce), longPress_(longPress) {}

  void begin(uint32_t now, bool display, Button wake = Button::NONE) {
    a_ = Key{}; b_ = Key{};
    display_ = display;
    active_ = false;
    pressed_ = false;
    timedOutHeld_ = false;
    suppress_ = wake != Button::NONE && display;
    releasedAt_ = now;
    releasing_ = true;
    if (suppress_) show(now);
    if (!display && wake != Button::NONE) {
      Key& key = wake == Button::A_SHORT ? a_ : b_;
      key.raw = key.down = true;
      key.changedAt = key.downAt = now;
    }
  }

  void setTimeout(uint32_t timeout) { timeout_=timeout; }
  // Measure from the first stable edge, before debounce and LCD startup.
  uint32_t wakeDelay(uint32_t now) const {
    return now-(a_.down ? a_.changedAt : b_.changedAt);
  }
  void show(uint32_t now) { active_ = display_; lastActivity_ = now; }
  void hide() { active_ = false; }
  // Also prevent a held key from restarting the rail in diagnostic mode.
  void abortWake() {
    hide();
    if (held()) { timedOutHeld_=true; waitForRelease(); }
  }
  bool active() const { return active_; }
  uint8_t downMask() const { return (a_.down ? 1 : 0) | (b_.down ? 2 : 0); }
  uint32_t lowerHeldMs(uint32_t now) const {
    return !suppress_ && b_.raw && b_.down && !b_.longFired ? now-b_.downAt : 0;
  }
  // A key can go down while the first LCD frame is being transferred.
  void waitForRelease() { suppress_=true; releasing_=false; pressed_=false; }
  bool pressed() const { return pressed_; }
  bool suppressed() const { return suppress_; }
  bool held() const { return a_.raw || b_.raw || a_.down || b_.down || suppress_; }

  Button poll(bool a, bool b, uint32_t now, bool actionsBlocked = false) {
    const bool aWasDown = a_.down, bWasDown = b_.down;
    const Button ea = update(a_, a, now, Button::A_SHORT, Button::A_LONG);
    const Button eb = update(b_, b, now, Button::B_SHORT, Button::B_LONG);
    pressed_ = !actionsBlocked && !suppress_ && ((!aWasDown && a_.down) || (!bWasDown && b_.down));
    // Two overlapping gestures cannot select an item and confirm it with
    // an already held key. Keep the real pin mask for diagnostic keytest.
    if (display_ && active_ && (a || aWasDown) && (b || bWasDown)) {
      waitForRelease();
    }
    // OTA, LCD startup or a changed screen: block the entire gesture even
    // if the device becomes ready before the buttons are released.
    if (actionsBlocked && (a_.raw || b_.raw || a_.down || b_.down ||
                           ea != Button::NONE || eb != Button::NONE)) {
      if (display_ && !active_ && !timedOutHeld_ && (a_.down || b_.down)) show(now);
      waitForRelease();
    }
    // A stuck button must not power the LCD indefinitely, even during OTA
    // or a wake-only hold. Keep reporting the real pins and block commands
    // and repeat wakes until both contacts have been released.
    if (active_ && (a_.down || b_.down) && now-lastActivity_>=timeout_) {
      hide();
      timedOutHeld_ = true;
      waitForRelease();
    }
    if (suppress_) {
      if (a || b) releasing_ = false;
      else if (!releasing_) { releasing_ = true; releasedAt_ = now; }
      else if (now - releasedAt_ >= debounce_) {
        suppress_ = false;
        timedOutHeld_ = false;
        a_ = Key{}; b_ = Key{};
        lastActivity_ = now;
      }
      return Button::NONE;
    }
    // A hidden display consumes the whole gesture, including the other button.
    if (display_ && !active_ && (a_.down || b_.down)) {
      show(now);
      waitForRelease();
      return Button::NONE;
    }
    if (active_ && !held() && now - lastActivity_ >= timeout_) hide();
    return ea != Button::NONE ? ea : eb;
  }

 private:
  struct Key {
    bool raw = false, down = false, longFired = false;
    uint32_t changedAt = 0, downAt = 0;
  };
  Button update(Key& key, bool raw, uint32_t now, Button shortEvent, Button longEvent) {
    if (raw != key.raw) {
      // A frame or SD write can hide the long threshold. A release observed
      // that late is neither proof of a hold nor a safe tap (e.g. pause).
      // Also cover delayed down debounce and a bouncing release.
      if (!raw && key.down && (now-key.downAt>=longPress_ ||
                               now-key.changedAt>=longPress_+debounce_))
        key.longFired = true;
      // Release was sampled once, then LCD/SD delayed the next poll
      // until another press. Never count that gap towards a long hold.
      // Keep sub-debounce chatter and already consumed holds unchanged.
      if (raw && key.down && !key.longFired && now-key.changedAt>=debounce_)
        key.down = false;
      key.raw = raw;
      key.changedAt = now;
    }
    if (key.down != key.raw && now - key.changedAt >= debounce_) {
      key.down = key.raw;
      lastActivity_ = now;
      if (key.down) {
        key.downAt = now;
        key.longFired = false;
      } else if (!key.longFired) return shortEvent;
    }
    if (key.raw && key.down && !key.longFired && now - key.downAt >= longPress_ &&
        now - key.changedAt >= debounce_) {
      key.longFired = true;
      lastActivity_ = now;
      return longEvent;
    }
    return Button::NONE;
  }
  Key a_, b_;
  uint32_t timeout_, debounce_, longPress_;
  uint32_t lastActivity_ = 0, releasedAt_ = 0;
  bool timedOutHeld_ = false;
  bool display_ = false, active_ = false, suppress_ = false, releasing_ = false, pressed_ = false;
};

}  // namespace screeninput
