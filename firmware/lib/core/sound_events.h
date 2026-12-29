#pragma once
#include "polimer_sounds.h"
#include "hike_menu.h"
#include "device_options.h"

namespace polimer_sounds {

inline Id navigation(const hike::Menu& before, const hike::Menu& after,
                     screeninput::Button key, screeninput::Button command) {
  using hike::Page;
  using screeninput::Button;
  if (key==Button::NONE || command!=Button::NONE) return Id::None; // await the actual result
  if (before.page==after.page) {
    if (before.zoom!=after.zoom) return Id::Zoom;
    if (after.page==Page::MarkRoute && before.recent.current().id!=after.recent.current().id)
      return Id::Next;
    return before.selected!=after.selected ? Id::Next : Id::None;
  }
  if (before.confirming() && key==Button::B_LONG) return Id::None;
  if (after.page==Page::Home) return Id::Home;
  if (before.confirming() || (after.page==Page::List && before.page!=Page::Home)) return Id::Back;
  if (before.list() || before.page==Page::Home || after.confirming()) return Id::Open;
  return Id::Next;
}

inline Id edit(const options::Editor& before, const options::Editor& after, bool changedRow) {
  if (after.notice==options::Notice::Changed) return Id::None;
  if (before.editing!=after.editing) return after.editing ? Id::Open : Id::Back;
  return changedRow || before.value!=after.value ? Id::Next : Id::None;
}

inline Id hikeChange(uint8_t action, uint32_t before, uint32_t after) {
  if (before==after) return Id::None; // successful replay
  switch (action) {
    case hike::START: return Id::Start;
    case hike::RESUME: return Id::Recover;
    case hike::FINISH: return Id::Finish;
    default: return Id::None;
  }
}

inline Id recordingChange(bool before, bool after) {
  if (before==after) return Id::None;
  return after ? Id::Resume : Id::Pause;
}

inline Id alert(uint8_t due, uint8_t active) {
  if (due & proto::AL_SD_ERROR) return Id::Sd;
  if (due & proto::AL_CRIT_BATT) return Id::Critical;
  if ((due & proto::AL_LOW_BATT) && !(active & proto::AL_CRIT_BATT)) return Id::Low;
  return Id::None;
}
} // namespace polimer_sounds
