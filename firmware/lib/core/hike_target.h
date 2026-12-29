#pragma once

#include "hike_navigation.h"
#include "hike_state.h"

namespace hike {

// Same 20-byte NVS layout as navNext and navActive since 0.1.39. The revision
// guards writes. Resume keeps using the target bound to this immutable hike ID.
struct TargetRecord {
  TargetRecord(uint32_t hike = 0, uint32_t revision = 0,
               navigation::Coordinate position = {}, uint32_t enabled = 0)
      : hike(hike), revision(revision), position(position), enabled(enabled) {}
  uint32_t hike;
  uint32_t revision;
  navigation::Coordinate position;
  uint32_t enabled;

  bool valid() const {
    return revision && enabled <= 1 && position.valid() &&
           (enabled || (!position.lat7 && !position.lon7));
  }

  bool operator==(const TargetRecord& other) const {
    return hike == other.hike && revision == other.revision && enabled == other.enabled &&
           position.lat7 == other.position.lat7 && position.lon7 == other.position.lon7;
  }
};
static_assert(sizeof(TargetRecord) == 20, "Keep the original navigation NVS record");

template<class Prefs>
bool readTarget(Prefs& prefs, const char* key, TargetRecord& record) {
  return prefs.getBytesLength(key) == sizeof(record) &&
      prefs.getBytes(key, &record, sizeof(record)) == sizeof(record) && record.valid();
}

template<class Prefs>
bool saveTarget(Prefs& prefs, const char* key, const TargetRecord& record) {
  if (!record.valid()) return false;
  TargetRecord check;
  if (readTarget(prefs, key, check) && check == record) return true;
  return prefs.putBytes(key, &record, sizeof(record)) == sizeof(record) &&
         readTarget(prefs, key, check) && check == record;
}

template<class Prefs>
uint8_t applyTarget(Prefs& prefs, const State& state, const proto::Command& command,
                    TargetRecord& pending, TargetRecord& current, bool* changed=nullptr) {
  if (changed) *changed=false;
  const bool active = command.code == proto::CMD_ACTIVE_TARGET;
  if (!active && command.code != proto::CMD_HIKE_TARGET) return proto::ACK_UNSUPPORTED;
  if (!valid(state) || command.time != state.id || command.revision != state.revision ||
      (active ? state.phase != ACTIVE : (state.phase != IDLE && state.phase != ENDED)))
    return proto::ACK_BUSY;
  // Pausing measurements neither ends a hike nor changes its revision.
  const TargetRecord candidate{state.id, state.revision, {command.lat7, command.lon7}, command.flag};
  if (!saveTarget(prefs, active ? "navActive" : "navNext", candidate)) return proto::ACK_BUSY;
  // An ACK retry still verifies persistent storage, but needs no new LCD frame.
  auto& destination = active ? current : pending;
  if (changed) *changed=!(destination==candidate);
  destination = candidate;
  return proto::ACK_OK;
}

}  // namespace hike
