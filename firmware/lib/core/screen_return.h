#pragma once
#include "hike_menu.h"
#include "device_options.h"

namespace hike {

// A single-use RTC bookmark. No cursor into a destructive confirmation,
// button state, draft value, frame, GPS fix or sensor sample is retained.
struct ScreenReturn {
  uint64_t offMs;
  uint32_t id,revision,phase;
  Page page;
  uint8_t selected,zoom;
  bool recording;

  static bool safe(Page p) {
    switch (p) {
      case Page::List: case Page::Hike: case Page::Settings:
      case Page::Path: case Page::Track: case Page::Target: case Page::Return:
      case Page::Compass: case Page::Weather: case Page::Altitude: case Page::Sunset:
      case Page::Gps: case Page::Coordinates: case Page::DegreePosition: case Page::MinutePosition:
      case Page::Battery: case Page::Phone:
      case Page::Checks: case Page::Checks2: case Page::Checks3: case Page::Checks4:
        return true;
      default: return false;
    }
  }

  void clear() { page=Page::Home; }
  void remember(uint64_t at,const Menu& menu,const State& state,bool rec) {
    *this={at,state.id,state.revision,state.phase,menu.page,menu.selected,menu.zoom,rec};
    if (!safe(page)) clear();
  }
  bool take(uint64_t pressedMs,Menu& menu,const State& state,bool rec,bool target) {
    const Page dest=page;
    clear();
    if (!safe(dest) || pressedMs<offMs || pressedMs-offMs>10000 ||
        phase==ERROR || phase==RECOVERY || phase!=state.phase || id!=state.id ||
        revision!=state.revision || recording!=rec || (dest==Page::Target && !target))
      return false;
    Menu candidate=menu;
    candidate.page=dest;
    if (dest==Page::Settings ? selected>=options::count :
        candidate.list() && selected>=candidate.count(static_cast<Phase>(phase))) return false;
    menu.page=dest;
    menu.selected=selected;
    menu.zoom=(zoom==2 || zoom==4) ? zoom : 1;
    return true;
  }
};
} // namespace hike
