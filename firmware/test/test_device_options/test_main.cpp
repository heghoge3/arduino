#include <unity.h>
#include <initializer_list>
#include <map>
#include <string>
#include "screen_return.h"
#include "body_navigation.h"

using namespace options;
using screeninput::Button;
using hike::Menu;
using hike::Page;

void setUp() {}
void tearDown() {}

struct Store {
  std::map<std::string,uint16_t> data;
  bool fail=false,wrongRead=false;
  unsigned writes=0;
  unsigned putUShort(const char* key,uint16_t value) {
    ++writes;
    if (fail) return 0;
    data[key]=value;
    return 2;
  }
  unsigned putUChar(const char* key,uint8_t value) { return putUShort(key,value)/2; }
  uint16_t getUShort(const char* key,uint16_t fallback) {
    return wrongRead || !data.count(key) ? fallback : data[key];
  }
  uint8_t getUChar(const char* key,uint8_t fallback) { return getUShort(key,fallback); }
};

void defaults_and_roundtrip() {
  Store store;
  Values v;
  loadLocal(store,v);
  TEST_ASSERT_EQUAL(15,v.screenS);
  TEST_ASSERT_EQUAL(0,v.pressureUnit);
  TEST_ASSERT_EQUAL(0,v.kilometerBell);
  TEST_ASSERT_EQUAL(0,store.writes);
  for (uint8_t row=0; row<uint8_t(Item::Back);++row) {
    const auto item=Item(row);
    const auto c=choices(item);
    for (unsigned j=0;j<c.size;++j) {
      TEST_ASSERT_TRUE(save(store,v,item,c.values[j]));
      TEST_ASSERT_EQUAL(c.values[j],get(v,item));
    }
  }
  Values after;
  loadLocal(store,after);
  TEST_ASSERT_EQUAL(60,after.screenS);
  TEST_ASSERT_EQUAL(2,after.sound);
  TEST_ASSERT_EQUAL(1,after.kilometerBell);
  TEST_ASSERT_EQUAL(1,after.pressureUnit);
  TEST_ASSERT_EQUAL(1,after.tempUnit);
  TEST_ASSERT_EQUAL(1,store.data["gm"]);
  TEST_ASSERT_EQUAL(600,store.data["gp"]);
  TEST_ASSERT_EQUAL(60,store.data["lm"]);
  TEST_ASSERT_EQUAL(600,store.data["lc"]);
  store.data["lcdS"]=0;
  store.data["lcdSound"]=88;
  store.data["lcdKm"]=2;
  loadLocal(store,after);
  TEST_ASSERT_EQUAL(15,after.screenS);
  TEST_ASSERT_EQUAL(0,after.sound);
  TEST_ASSERT_EQUAL(0,after.kilometerBell);
}

void invalid_or_failed_save_never_changes_live_value() {
  Store store;
  Values v;
  TEST_ASSERT_FALSE(save(store,v,Item::Screen,0));
  TEST_ASSERT_FALSE(save(store,v,Item::Gps,2));
  TEST_ASSERT_FALSE(save(store,v,Item::Kilometer,2));
  TEST_ASSERT_FALSE(save(store,v,Item::Back,0));
  TEST_ASSERT_EQUAL(0,store.writes);
  store.fail=true;
  TEST_ASSERT_FALSE(save(store,v,Item::Screen,60));
  TEST_ASSERT_EQUAL(15,v.screenS);
  store.fail=false;
  store.wrongRead=true;
  TEST_ASSERT_FALSE(save(store,v,Item::Gps,1));
  TEST_ASSERT_EQUAL(0,v.gpsMode);
}

void retry_lost_lcd_confirmation_without_rewriting_nvs() {
  for (uint8_t row=0;row<uint8_t(Item::Back);++row) {
    const auto item=Item(row);
    Store store;
    Values v;
    const auto old=get(v,item);
    auto c=choices(item);
    const auto target=c.values[old==c.values[0]?1:0];
    store.wrongRead=true;
    TEST_ASSERT_FALSE(save(store,v,item,target));
    TEST_ASSERT_EQUAL(old,get(v,item));
    TEST_ASSERT_EQUAL(1,store.writes);
    store.wrongRead=false;
    // Once the key reads back exactly, a retry does not need another write.
    store.fail=true;
    TEST_ASSERT_TRUE(save(store,v,item,target));
    TEST_ASSERT_EQUAL(target,get(v,item));
    TEST_ASSERT_EQUAL(1,store.writes);
    for (unsigned n=0;n<1000;++n) TEST_ASSERT_TRUE(save(store,v,item,target));
    TEST_ASSERT_EQUAL(1,store.writes);
  }
}

void editor_keeps_custom_ble_intervals_and_detects_conflicts() {
  Values v;
  v.logMovingS=42;
  uint8_t row=uint8_t(Item::Moving);
  Editor e;
  e.input(Button::A_SHORT,row,v);
  TEST_ASSERT_EQUAL(42,e.value);
  for (int i=0;i<6;++i) e.input(Button::B_SHORT,row,v);
  TEST_ASSERT_EQUAL(42,e.value);
  TEST_ASSERT_EQUAL(Action::Stay,e.input(Button::A_SHORT,row,v));
  TEST_ASSERT_FALSE(e.editing);
  e.input(Button::A_SHORT,row,v);
  e.input(Button::B_SHORT,row,v);
  TEST_ASSERT_EQUAL(5,e.value);
  TEST_ASSERT_EQUAL(Action::Save,e.input(Button::A_SHORT,row,v));
  e.result(false);
  TEST_ASSERT_TRUE(e.editing);
  TEST_ASSERT_EQUAL(42,v.logMovingS);
  v.logMovingS=18;
  TEST_ASSERT_EQUAL(Action::Stay,e.input(Button::A_SHORT,row,v));
  TEST_ASSERT_EQUAL(Notice::Changed,e.notice);
  TEST_ASSERT_FALSE(e.editing);
  e.input(Button::A_SHORT,row,v);
  e.input(Button::B_SHORT,row,v);
  TEST_ASSERT_EQUAL(Action::Stay,e.input(Button::B_LONG,row,v));
  TEST_ASSERT_EQUAL(18,v.logMovingS);
  TEST_ASSERT_EQUAL(Action::Exit,e.input(Button::B_LONG,row,v));
}

void kilometer_choice_can_be_cancelled_or_saved_in_isolation() {
  Store store;
  Values v;
  v.sound=uint8_t(Sound::Silent);
  uint8_t row=uint8_t(Item::Sound);
  Editor e;
  e.input(Button::B_SHORT,row,v);
  TEST_ASSERT_EQUAL(uint8_t(Item::Kilometer),row);
  e.input(Button::A_SHORT,row,v);
  e.input(Button::B_SHORT,row,v);
  e.input(Button::B_LONG,row,v);
  TEST_ASSERT_FALSE(e.editing || v.kilometerBell || store.writes);
  for (uint8_t enabled:{1,0}) {
    e.input(Button::A_SHORT,row,v);
    e.input(Button::B_SHORT,row,v);
    TEST_ASSERT_EQUAL(Action::Save,e.input(Button::A_SHORT,row,v));
    TEST_ASSERT_TRUE(save(store,v,Item(row),e.value));
    e.result(true);
    TEST_ASSERT_EQUAL(enabled,v.kilometerBell);
    TEST_ASSERT_EQUAL(uint8_t(Sound::Silent),v.sound);
    TEST_ASSERT_EQUAL(1,store.data.size());
    TEST_ASSERT_EQUAL(enabled,store.data["lcdKm"]);
  }
}

void sound_and_unit_choices_are_local() {
  for (uint8_t mode:{0,1,2}) {
    TEST_ASSERT_EQUAL(mode==0,audible(mode,false,false));
    TEST_ASSERT_EQUAL(mode<2,audible(mode,true,false));
    TEST_ASSERT_TRUE(audible(mode,false,true));
  }
  TEST_ASSERT_FLOAT_WITHIN(.01,-40,temperature(-40,1));
  TEST_ASSERT_FLOAT_WITHIN(.01,68,temperature(20,1));
  TEST_ASSERT_FLOAT_WITHIN(.01,760,pressure(1013.25f,1));
  TEST_ASSERT_FLOAT_WITHIN(.01,-1.5,pressure(-2,1));
}

void wake_is_measured_from_darkness_at_the_first_edge() {
  screeninput::Controls keys(15000,30,1500);
  hike::State h; h.phase=hike::ACTIVE; h.id=123;
  for (unsigned delay:{0,9999,10000,10001,60000}) {
    const uint32_t start=UINT32_MAX-20000;
    keys.begin(start,true);
    keys.show(start);
    keys.poll(false,false,start+14999);
    TEST_ASSERT_TRUE(keys.active());
    keys.poll(false,false,start+15000);
    TEST_ASSERT_FALSE(keys.active());
    hike::ScreenReturn bookmark{};
    Menu menu;
    menu.page=Page::Track;
    menu.zoom=4;
    const uint64_t off=uint64_t(start)+15000;
    bookmark.remember(off,menu,h,true);
    menu.home();
    keys.poll(false,true,start+15000+delay);
    const uint64_t now=off+delay+30;
    TEST_ASSERT_EQUAL(Button::NONE,keys.poll(false,true,uint32_t(now)));
    TEST_ASSERT_TRUE(keys.active());
    TEST_ASSERT_FALSE(keys.pressed());
    const uint64_t edge=now-keys.wakeDelay(uint32_t(now));
    TEST_ASSERT_EQUAL(delay<=10000,bookmark.take(edge,menu,h,true,true));
    TEST_ASSERT_EQUAL(delay<=10000 ? Page::Track : Page::Home,menu.page);
    TEST_ASSERT_EQUAL(delay<=10000 ? 4 : 1,menu.zoom);
    TEST_ASSERT_FALSE(bookmark.take(edge,menu,h,true,true));
    TEST_ASSERT_EQUAL(Button::NONE,keys.poll(false,true,uint32_t(now+1600)));
  }
}

void changed_timeout_preserves_independent_return_window() {
  screeninput::Controls c(15000,30,1500);
  for (unsigned s:{10,15,30,60}) {
    c.setTimeout(s*1000);
    c.begin(0,true);
    c.show(0);
    c.poll(false,false,s*1000-1);
    TEST_ASSERT_TRUE(c.active());
    c.poll(false,false,s*1000);
    TEST_ASSERT_FALSE(c.active());
    Menu m; m.page=Page::Settings; m.selected=4;
    hike::State h;
    hike::ScreenReturn mark{};
    mark.remember(s*1000,m,h,false);
    m.home();
    TEST_ASSERT_TRUE(mark.take(s*1000+10000,m,h,false,false));
    TEST_ASSERT_EQUAL(Page::Settings,m.page);
    TEST_ASSERT_EQUAL(4,m.selected);
  }
}

void stale_or_destructive_pages_cannot_resume() {
  Menu m;
  hike::ScreenReturn b{};
  hike::State h; h.phase=hike::ACTIVE; h.id=33;
  for (Page p:{Page::Start,Page::Finish,Page::Resume,Page::Power,Page::PowerEnd,
               Page::PowerKeep,Page::Pair,Page::Failed,Page::Pause}) {
    m.page=p; b.remember(500,m,h,true); m.home();
    TEST_ASSERT_FALSE(b.take(550,m,h,true,true));
    TEST_ASSERT_EQUAL(Page::Home,m.page);
  }
  m.page=Page::Target;
  b.remember(500,m,h,true); TEST_ASSERT_FALSE(b.take(600,m,h,true,false));
  b.remember(500,m,h,true); TEST_ASSERT_FALSE(b.take(600,m,h,false,true));
  b.remember(500,m,h,true); TEST_ASSERT_FALSE(b.take(400,m,h,true,true));
  b.remember(500,m,h,true); ++h.revision; TEST_ASSERT_FALSE(b.take(600,m,h,true,true));
  b.remember(500,m,h,true); ++h.id; TEST_ASSERT_FALSE(b.take(600,m,h,true,true));
  b.remember(500,m,h,true); h.phase=hike::RECOVERY; TEST_ASSERT_FALSE(b.take(600,m,h,true,true));
}

void zoom_cycle_and_map_clipping() {
  Menu m; m.page=Page::Track;
  for (unsigned z:{2,4,1}) {
    m.input(Button::B_LONG,hike::ACTIVE);
    TEST_ASSERT_EQUAL(Page::Track,m.page);
    TEST_ASSERT_EQUAL(z,m.zoom);
  }
  navigation::Track track;
  proto::Point p{}; p.src=1; p.lat7=-40000; p.lon7=-100000;
  track.append(p);
  const navigation::Coordinate origin{0,0};
  navigation::Overview whole(track,origin,nullptr,false),detail(track,origin,nullptr,false,4);
  TEST_ASSERT_DOUBLE_WITHIN(.0001,whole.metresPerPixel()/4,detail.metresPerPixel());
  TEST_ASSERT_EQUAL(72,detail.pixel(origin).x);
  TEST_ASSERT_EQUAL(25,detail.pixel(origin).y);
  navigation::Pixel a{-400,18},b{320,18};
  TEST_ASSERT_TRUE(detail.clip(a,b));
  TEST_ASSERT_EQUAL(22,a.x); TEST_ASSERT_EQUAL(127,b.x);
  a={25,333}; b={25,-300};
  TEST_ASSERT_TRUE(detail.clip(a,b));
  TEST_ASSERT_EQUAL(49,a.y); TEST_ASSERT_EQUAL(0,b.y);
  a={-90,-10}; b={10,-10};
  TEST_ASSERT_FALSE(detail.clip(a,b));
  navigation::Overview banner(track,origin,nullptr,true,2);
  a={60,0}; b={90,30};
  TEST_ASSERT_TRUE(banner.clip(a,b));
  TEST_ASSERT_EQUAL(10,a.y);
  TEST_ASSERT_EQUAL(70,a.x);
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(defaults_and_roundtrip);
  RUN_TEST(retry_lost_lcd_confirmation_without_rewriting_nvs);
  RUN_TEST(invalid_or_failed_save_never_changes_live_value);
  RUN_TEST(editor_keeps_custom_ble_intervals_and_detects_conflicts);
  RUN_TEST(kilometer_choice_can_be_cancelled_or_saved_in_isolation);
  RUN_TEST(sound_and_unit_choices_are_local);
  RUN_TEST(wake_is_measured_from_darkness_at_the_first_edge);
  RUN_TEST(changed_timeout_preserves_independent_return_window);
  RUN_TEST(stale_or_destructive_pages_cannot_resume);
  RUN_TEST(zoom_cycle_and_map_clipping);
  return UNITY_END();
}
