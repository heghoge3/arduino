#include "fixture.h"
namespace {
const String sidecar=String("/tracks/")+std::to_string(hikeId)+".end";
hike::State ended() {
  hike::State value{};
  value.phase=hike::ENDED;
  value.id=hikeId;
  value.endedAt=hikeId+120;
  hike::seal(value);
  return value;
}
bool save(const hike::State& s) { return storage::saveCompletion(hikeId,&s,sizeof(s)); }
void identical() {
  setup(true);
  auto state=ended();
  assert(storage::appendPoint(point(1),{}));
  assert(save(state));
  const auto original=SD.data;
  SD.shortWrite=1;
  assert(save(state));
  assert(SD.shortWrite==1 && SD.data==original); // No new write for an intact mirror.
  SD.shortWrite=0;
  SD.shortRead=1;
  assert(!save(state));
  assert(SD.data==original);
  ++state.revision;
  hike::seal(state);
  assert(!save(state));
  assert(SD.data==original);
}
void interrupted(size_t cut) {
  setup(true);
  const auto state=ended();
  if (cut) SD.partial=cut;
  else SD.shortWrite=1;
  assert(!save(state));
  assert(SD.data[sidecar].size()==cut);
  const auto partial=SD.data;
  SD.shortWrite=1;
  assert(!save(state) && SD.data==partial);
  assert(save(state));
  hike::State restored;
  assert(storage::readCompletion(hikeId,&restored,sizeof(restored)));
  assert(!memcmp(&state,&restored,sizeof(state)));
}
void corruption() {
  setup(false);
  auto state=ended();
  assert(storage::appendPoint(point(1),{}));
  assert(save(state));
  const auto healthy=SD.data;
  SD.data[sidecar][7]^=1;
  assert(save(state) && SD.data==healthy);  // NVS is authoritative for a malformed mirror.
  assert(!storage::saveCompletion(hikeId,nullptr,sizeof(state)));
  assert(!storage::saveCompletion(hikeId+1,&state,sizeof(state)));
  state.phase=hike::ACTIVE;
  hike::seal(state);
  assert(!save(state));
  assert(SD.data==healthy);
}
}
int main() {
  identical();
  for(size_t cut=0;cut<sizeof(hike::State);cut++) interrupted(cut);
  corruption();
  puts("PASS: completion mirror reuse, 42 cases including every torn length");
}
