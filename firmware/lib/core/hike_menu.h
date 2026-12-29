#pragma once

#include "hike_state.h"
#include "screen_input.h"
#include "mark_destination.h"

namespace hike {

// Each destination is also the item displayed in a list. The same lookup
// supplies the renderer and the button handler, including the live hike state.
enum class Page : uint8_t {
  Home, List, Hike, Path, Track, Target, Return, Compass, Weather, Altitude, Sunset,
  Gps, Coordinates, Battery, Phone, Checks, Checks2, Checks3, Checks4, Settings,
  Start, Finish, Resume, Pause, Pair, Power, PowerKeep, PowerEnd, Failed, Motion, Mark, MarkResult, MarkRoute, DegreePosition, MinutePosition, Sunrise
};

class Menu {
 public:
  using Key = screeninput::Button;
  Page page = Page::Home;
  bool powerAvailable = false;
  bool recording = false;
  bool hasTarget = false;
  marks::Recent recent{};
  bool navigationPage() const {
    return page==Page::Track || page==Page::Target || page==Page::Return || page==Page::MarkRoute;
  }
  bool usesCompass() const { return page==Page::Compass || navigationPage(); }
  uint8_t selected = 0;
  uint8_t zoom = 1;

  void home() { page = Page::Home; selected = 0; zoom=1; recent={}; }
  bool list() const { return page == Page::List || page == Page::Hike || page == Page::Power; }
  bool confirming() const {
    return page == Page::Start || page == Page::Finish || page == Page::Resume ||
           page == Page::PowerEnd || page == Page::PowerKeep || page == Page::Pair || page == Page::Mark;
  }

  uint8_t count(Phase phase) const {
    if (page == Page::Hike || page == Page::Power) return open(phase) ? 3 : 2;
    return sizeof(items_) / sizeof(items_[0]) + (canMark(phase) ? 1 : 0) + (powerAvailable && phase != ERROR ? 1 : 0);
  }

  Page item(uint8_t index, Phase phase) const {
    if (page == Page::Hike || page == Page::Power) {
      if (index == count(phase)-1) return Page::List;
      if (page == Page::Power) return index == 0 ? Page::PowerKeep : Page::PowerEnd;
      if (phase == ERROR) return Page::Checks;
      if (index == 1) return Page::Finish;
      if (phase == RECOVERY) return Page::Resume;
      return phase == ACTIVE ? Page::Pause : Page::Start;
    }
    if (canMark(phase)) {
      if (index == 1) return Page::Mark;
      if (index > 1) --index;
    }
    return index < sizeof(items_) / sizeof(items_[0]) ? items_[index] : Page::Power;
  }

  // Short down always goes to the destination printed next to its triangle.
  Page next() const {
    switch (page) {
      case Page::Home: return Page::Compass;
      case Page::Path: return Page::Track;
      case Page::Track: return hasTarget ? Page::Target : Page::Return;
      case Page::Target: return Page::Return;
      case Page::Return: return recent.current().id ? Page::MarkRoute : Page::Path;
      case Page::MarkRoute: return recent.nextId() ? Page::MarkRoute : Page::Path;
      case Page::Weather: return Page::Altitude;
      case Page::Altitude: return Page::Sunset;
      case Page::Sunset: return Page::Sunrise;
      case Page::Sunrise: return Page::Weather;
      case Page::Gps: return Page::Coordinates;
      case Page::Coordinates: return Page::DegreePosition;
      case Page::DegreePosition: return Page::MinutePosition;
      case Page::MinutePosition: return Page::Gps;
      case Page::Phone: return Page::Pair;
      case Page::Motion: return Page::Motion;
      case Page::Checks: return Page::Checks2;
      case Page::Checks2: return Page::Checks3;
      case Page::Checks3: return Page::Checks4;
      case Page::Checks4: return Page::Checks;
      default: return Page::Home;
    }
  }

  void menu(Phase phase) {
    const Page group = section();
    recent={};
    zoom=1;
    page = Page::List;
    selected = 0;
    if (group == Page::Home) return;
    for (uint8_t i = 0; i < count(phase); ++i) {
      if (item(i, phase) == group) selected = i;
    }
  }

  Key input(Key key, Phase phase) {
    if (key == Key::A_LONG) { home(); return Key::NONE; }
    if (confirming()) {
      if (key == Key::A_SHORT) {
        if (page == Page::Mark) menu(phase);
        else { page = section(); selected = 0; }
      } else if (key == Key::B_LONG) {
        const auto command = confirmed(phase);
        if (page == Page::Pair) page = Page::Phone;
        else home(); // consume once, even if the caller cannot complete it
        return command;
      }
      return Key::NONE;
    }
    if (page==Page::Motion && key==Key::B_LONG) return Key::MOTION_TEST;
    if (page==Page::Track && key==Key::B_LONG) {
      zoom=zoom==1 ? 2 : zoom==2 ? 4 : 1;
      return Key::NONE;
    }
    if (key == Key::B_LONG) { menu(phase); return Key::NONE; }
    if (list()) {
      if (key == Key::B_SHORT) selected = (selected+1) % count(phase);
      if (key != Key::A_SHORT) return Key::NONE;
      const Page choice = item(selected, phase);
      if (choice == Page::List) menu(phase);
      else if (choice == Page::Pause) return Key::HIKE_PAUSE;
      else { page = choice; selected = 0; }
    } else if (key == Key::A_SHORT) menu(phase);
    else if (key == Key::B_SHORT) {
      if (page == Page::MarkRoute && recent.advance()) return Key::NONE;
      page = next();
    }
    return Key::NONE;
  }

 private:
  bool canMark(Phase phase) const { return recording && phase == ACTIVE; }
  static bool open(Phase phase) { return phase == ACTIVE || phase == RECOVERY; }
  Page section() const {
    switch (page) {
      case Page::Start: case Page::Resume: case Page::Finish: case Page::Failed: return Page::Hike;
      case Page::PowerKeep: case Page::PowerEnd: return Page::Power;
      case Page::Track: case Page::Target: case Page::Return: case Page::MarkRoute: return Page::Path;
      case Page::Altitude: case Page::Sunset: case Page::Sunrise: return Page::Weather;
      case Page::Coordinates: case Page::DegreePosition: case Page::MinutePosition: return Page::Gps;
      case Page::Pair: return Page::Phone;
      case Page::Checks2: case Page::Checks3: case Page::Checks4: return Page::Checks;
      default: return page;
    }
  }
  Key confirmed(Phase phase) const {
    if (page == Page::Mark && canMark(phase)) return Key::HIKE_MARK;
    if (page == Page::Start && (phase == IDLE || phase == ENDED)) return Key::HIKE_START;
    if (page == Page::Resume && phase == RECOVERY) return Key::HIKE_RESUME;
    if (page == Page::Finish && open(phase)) return Key::HIKE_FINISH;
    if (page == Page::Pair) return Key::PAIR;
    if (powerAvailable && phase != ERROR) {
      if (page == Page::PowerEnd && open(phase)) return Key::POWER_FINISH;
      if (page == Page::PowerKeep) return Key::POWER_OPEN;
    }
    return Key::NONE;
  }

  const Page items_[11] = {Page::Hike, Page::Path, Page::Compass, Page::Weather, Page::Gps,
                          Page::Battery, Page::Phone, Page::Checks, Page::Settings, Page::Motion, Page::Home};
};
} // namespace hike
