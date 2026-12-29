#pragma once
#include <stdint.h>
#include "screen_input.h"
#include "setting_store.h"
#include "config.h"

namespace options {
enum class Item : uint8_t { Screen, Sound, Kilometer, Gps, Pulse, Moving, Camp, Pressure, Temperature, Back };
enum class Sound : uint8_t { All, Alerts, Silent };
constexpr uint8_t count=uint8_t(Item::Back)+1;

// The four shared values use exactly the same NVS types and keys as BLE.
struct Values {
  uint16_t screenS=SCREEN_ON_MS/1000;
  uint8_t sound=0,pressureUnit=0,tempUnit=0;
  uint8_t gpsMode=0;
  uint16_t gpsPulseS=DEF_GPS_PULSE_S,logMovingS=DEF_LOG_MOVING_S,logCampS=DEF_LOG_CAMP_S;
  uint8_t kilometerBell=0;
};

inline uint16_t get(const Values& v,Item i) {
  switch (i) {
    case Item::Screen: return v.screenS;
    case Item::Sound: return v.sound;
    case Item::Kilometer: return v.kilometerBell;
    case Item::Gps: return v.gpsMode;
    case Item::Pulse: return v.gpsPulseS;
    case Item::Moving: return v.logMovingS;
    case Item::Camp: return v.logCampS;
    case Item::Pressure: return v.pressureUnit;
    case Item::Temperature: return v.tempUnit;
    default: return 0;
  }
}

struct Choices {
  const uint16_t* values;
  uint8_t size;
  bool contains(uint16_t v) const {
    for (uint8_t i=0;i<size;++i) if (values[i]==v) return true;
    return false;
  }
};
template<unsigned N> inline Choices list(const uint16_t (&a)[N]) { return {a,N}; }
inline Choices choices(Item item) {
  static const uint16_t screen[]={10,15,30,60};
  static const uint16_t sound[]={0,1,2};
  static const uint16_t binary[]={0,1};
  static const uint16_t pulse[]={15,30,60,120,300,600};
  static const uint16_t moving[]={5,10,15,30,60};
  static const uint16_t camp[]={30,60,120,300,600};
  switch (item) {
    case Item::Screen: return list(screen);
    case Item::Sound: return list(sound);
    case Item::Pulse: return list(pulse);
    case Item::Moving: return list(moving);
    case Item::Camp: return list(camp);
    case Item::Kilometer: case Item::Gps: case Item::Pressure: case Item::Temperature: return list(binary);
    default: return {nullptr,0};
  }
}

enum class Notice : uint8_t { None, Saved, Error, Changed };
enum class Action : uint8_t { Stay, Save, Exit, Home };
struct Editor {
  bool editing=false;
  Notice notice=Notice::None;
  uint16_t original=0,value=0;

  void cancel() { editing=false; notice=Notice::None; }
  Action input(screeninput::Button key,uint8_t& row,const Values& v) {
    using screeninput::Button;
    const Item item=Item(row);
    notice=Notice::None;
    if (key==Button::A_LONG) { cancel(); return Action::Home; }
    if (key==Button::B_LONG) {
      if (!editing) return Action::Exit;
      cancel(); return Action::Stay;
    }
    if (!editing) {
      if (key==Button::B_SHORT) row=(row+1)%count;
      if (key==Button::A_SHORT) {
        if (item==Item::Back) return Action::Exit;
        original=value=get(v,item);
        editing=true;
      }
    } else if (get(v,item)!=original) {
      editing=false; notice=Notice::Changed;
    } else if (key==Button::A_SHORT) {
      if (value!=original) return Action::Save;
      cancel();
    } else if (key==Button::B_SHORT) {
      const auto c=choices(item);
      // A custom interval set from the phone is also reachable on wraparound.
      uint8_t n=0;
      while (n<c.size && c.values[n]!=value) ++n;
      if (n==c.size) value=c.values[0];
      else if (n+1<c.size) value=c.values[n+1];
      else value=c.contains(original) ? c.values[0] : original;
    }
    return Action::Stay;
  }
  void result(bool ok) {
    editing=!ok;
    notice=ok ? Notice::Saved : Notice::Error;
  }
};

template<class Store>
void loadLocal(Store& store,Values& v) {
  v.screenS=store.getUShort("lcdS",SCREEN_ON_MS/1000);
  if (!choices(Item::Screen).contains(v.screenS)) v.screenS=SCREEN_ON_MS/1000;
  v.sound=store.getUChar("lcdSound",0);
  if (!choices(Item::Sound).contains(v.sound)) v.sound=0;
  v.kilometerBell=store.getUChar("lcdKm",0)==1;
  v.pressureUnit=store.getUChar("lcdPress",0)==1;
  v.tempUnit=store.getUChar("lcdTemp",0)==1;
}

// Commit only the edited key. Never copy a stale settings screen over other changes.
template<class Store>
bool save(Store& store,Values& v,Item item,uint16_t value) {
  if (!choices(item).contains(value)) return false;
  auto save8=[&](const char* key,uint8_t& field) {
    if (!settingstore::write8(store,key,uint8_t(value))) return false;
    field=uint8_t(value); return true;
  };
  auto save16=[&](const char* key,uint16_t& field) {
    if (!settingstore::write16(store,key,value)) return false;
    field=value; return true;
  };
  switch (item) {
    case Item::Screen: return save16("lcdS",v.screenS);
    case Item::Sound: return save8("lcdSound",v.sound);
    case Item::Kilometer: return save8("lcdKm",v.kilometerBell);
    case Item::Gps: return save8("gm",v.gpsMode);
    case Item::Pulse: return save16("gp",v.gpsPulseS);
    case Item::Moving: return save16("lm",v.logMovingS);
    case Item::Camp: return save16("lc",v.logCampS);
    case Item::Pressure: return save8("lcdPress",v.pressureUnit);
    case Item::Temperature: return save8("lcdTemp",v.tempUnit);
    default: return false;
  }
}

inline bool audible(uint8_t mode,bool alarm,bool find) {
  return find || mode==uint8_t(Sound::All) || (alarm && mode==uint8_t(Sound::Alerts));
}
inline float temperature(float c,uint8_t unit) { return unit ? c*1.8f+32 : c; }
inline float pressure(float hpa,uint8_t unit) { return unit ? hpa*0.75006168f : hpa; }
} // namespace options
