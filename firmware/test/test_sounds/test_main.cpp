#include <unity.h>
#include "sound_events.h"
#include "sound_player.h"
#include "logic.h"

using namespace polimer_sounds;
using screeninput::Button;
using hike::Page;

void setUp() {}
void tearDown() {}

void every_tone_gap_and_end_across_rollover() {
  const unsigned duration[]={243,159,130,285,540,22,73,82,178,75,164,157,234,170,365,3897,290,1139,750,1198,104};
  static_assert(sizeof(duration)/sizeof(*duration)==uint8_t(Id::Count),"choices");
  unsigned count=0;
  for (uint8_t i=0;i<uint8_t(Id::Count);i++) {
    Player p;
    const uint32_t start=UINT32_MAX-17;
    p.request(Id(i),0,start);
    uint32_t elapsed=0;
    for (unsigned j=0;j<kPatterns[i].count;++j) {
      const auto step=kPatterns[i].steps[j];
      ++count;
      TEST_ASSERT_EQUAL(step.hz,p.hz());
      TEST_ASSERT_EQUAL(step.onMs,p.remaining(start+elapsed));
      elapsed+=step.onMs;
      p.update(start+elapsed-1);
      TEST_ASSERT_EQUAL(step.hz,p.hz());
      p.update(start+elapsed);
      if (step.offMs) {
        TEST_ASSERT_EQUAL(0,p.hz());
        TEST_ASSERT_EQUAL(0,p.rgb());
        TEST_ASSERT_EQUAL(step.offMs,p.remaining(start+elapsed));
        elapsed+=step.offMs;
        p.update(start+elapsed);
      }
    }
    TEST_ASSERT_EQUAL(duration[i],elapsed);
    TEST_ASSERT_FALSE(p.busy());
    TEST_ASSERT_EQUAL(0,p.rgb());
    TEST_ASSERT_EQUAL(0,p.hz());
  }
  TEST_ASSERT_EQUAL(64,count);
}

void selected_variants_and_late_tick() {
  Player p;
  p.request(Id::Pause,0,0);
  TEST_ASSERT_EQUAL(2093,p.hz());
  p.update(47);
  p.update(105);
  TEST_ASSERT_EQUAL(1568,p.hz());
  TEST_ASSERT_EQUAL(54,p.remaining(105));
  p.request(Id::Resume,0,159);
  TEST_ASSERT_EQUAL(1568,p.hz());
  p.update(159+42);
  TEST_ASSERT_EQUAL(0,p.hz());
  p.update(159+78);
  TEST_ASSERT_EQUAL(2093,p.hz());
  p.request(Id::Critical,0,300);
  for (int i=0;i<3;++i) {
    p.update(300+448*i);
    TEST_ASSERT_EQUAL(2700,p.hz());
    TEST_ASSERT_EQUAL(302,p.remaining(300+448*i));
    p.update(300+448*i+302);
  }
  p.update(2000);
  TEST_ASSERT_FALSE(p.busy());
}

void missed_short_gap_does_not_merge_tones() {
  Player p;
  p.request(Id::Open,0,0);
  p.update(49); // 23 ms late, beyond the original 26..39 ms silence
  TEST_ASSERT_EQUAL(0,p.hz());
  TEST_ASSERT_EQUAL(13,p.remaining(49));
  p.update(62);
  TEST_ASSERT_EQUAL(2637,p.hz());
  p.update(95);
  TEST_ASSERT_EQUAL(2637,p.hz());
  p.update(96);
  TEST_ASSERT_FALSE(p.busy());
  p.request(Id::Open,0,200);
  p.update(500); // an entirely expired event must not restart
  TEST_ASSERT_FALSE(p.busy());
}

void modes_keep_lights_and_find() {
  for (uint8_t mode=0;mode<=2;mode++) {
    for (uint8_t i=0;i<uint8_t(Id::Count);i++) {
      Player p;
      const Id id=Id(i);
      p.request(id,mode,7);
      bool warning=id==Id::Low || id==Id::Critical || id==Id::Sd;
      TEST_ASSERT_EQUAL(mode==0 || (mode==1 && warning) || id==Id::Find,p.hz()!=0);
      TEST_ASSERT_EQUAL(color(id,0),p.rgb());
    }
  }
  Player p;
  p.request(Id::Sd,0,0);
  p.request(Id::Save,2,10);
  TEST_ASSERT_EQUAL(0,p.hz());
  TEST_ASSERT_NOT_EQUAL(0,p.rgb());
  p.request(Id::Find,2,30);
  p.update(1139);
  TEST_ASSERT_TRUE(p.active()==Id::Find);
  TEST_ASSERT_EQUAL(2093,p.hz());
  p.request(Id::Next,0,1200);
  TEST_ASSERT_TRUE(p.active()==Id::Find);
  p.stop();
  TEST_ASSERT_FALSE(p.busy());
  TEST_ASSERT_EQUAL(0,p.hz());
  TEST_ASSERT_EQUAL(0,p.rgb());
}

void critical_over_low_sd_first_no_button_queue() {
  const uint8_t battery=proto::AL_LOW_BATT|proto::AL_CRIT_BATT;
  TEST_ASSERT_TRUE(alert(battery,battery)==Id::Critical);
  TEST_ASSERT_TRUE(alert(proto::AL_LOW_BATT,battery)==Id::None);
  TEST_ASSERT_TRUE(alert(proto::AL_SPOOF,proto::AL_SPOOF)==Id::None);
  const uint8_t all=battery|proto::AL_SD_ERROR;
  TEST_ASSERT_TRUE(alert(all,all)==Id::Sd);
  Player p;
  p.request(Id::Low,1,0);
  p.request(Id::Critical,1,20);
  TEST_ASSERT_TRUE(p.active()==Id::Critical);
  p.request(Id::Sd,1,60);
  p.request(Id::Critical,1,65);
  p.request(Id::Next,0,160);
  p.request(Id::Award,0,165);
  TEST_ASSERT_TRUE(p.active()==Id::Sd);
  p.update(1199);
  TEST_ASSERT_FALSE(p.busy());
  logic::Alerts a;
  TEST_ASSERT_TRUE(a.update(1,all).openWindow);
  a.ack(proto::AL_SD_ERROR);
  TEST_ASSERT_FALSE(a.update(100,all).openWindow);
  TEST_ASSERT_TRUE(a.update(601,all).openWindow);
  TEST_ASSERT_TRUE(alert(a.unacked(),a.active())==Id::Critical);
  a.ack(battery);
  TEST_ASSERT_FALSE(a.update(1201,all).openWindow);
}

Id press(hike::Menu& menu,Button key) {
  const auto before=menu;
  const Button command=menu.input(key,hike::IDLE);
  return polimer_sounds::navigation(before,menu,key,command);
}

void menu_confirm_only_after_commit() {
  hike::Menu menu;
  TEST_ASSERT_TRUE(press(menu,Button::A_LONG)==Id::None);
  TEST_ASSERT_TRUE(press(menu,Button::A_SHORT)==Id::Open);
  TEST_ASSERT_TRUE(press(menu,Button::A_SHORT)==Id::Open);
  TEST_ASSERT_TRUE(press(menu,Button::A_SHORT)==Id::Open);
  TEST_ASSERT_TRUE(press(menu,Button::B_SHORT)==Id::None);
  TEST_ASSERT_TRUE(press(menu,Button::A_SHORT)==Id::Back);
  TEST_ASSERT_TRUE(press(menu,Button::A_SHORT)==Id::Open);
  TEST_ASSERT_TRUE(press(menu,Button::B_LONG)==Id::None);
  hike::State current,next;
  hike::seal(current);
  TEST_ASSERT_EQUAL(proto::ACK_OK,hike::transition(current,hike::START,0,1,88,500,500,next));
  TEST_ASSERT_TRUE(hikeChange(hike::START,current.revision,next.revision)==Id::Start);
  current=next;
  TEST_ASSERT_TRUE(hike::replay(current,hike::START,0,1,88));
  TEST_ASSERT_TRUE(hikeChange(hike::START,current.revision,next.revision)==Id::None);
  TEST_ASSERT_TRUE(recordingChange(true,false)==Id::Pause);
  TEST_ASSERT_TRUE(recordingChange(false,false)==Id::None);
  TEST_ASSERT_TRUE(recordingChange(false,true)==Id::Resume);
  TEST_ASSERT_TRUE(hikeChange(hike::RESUME,3,4)==Id::Recover);
  TEST_ASSERT_TRUE(hikeChange(hike::FINISH,4,4)==Id::None);
  TEST_ASSERT_TRUE(hikeChange(hike::FINISH,4,5)==Id::Finish);
}

void wake_hold_and_release() {
  screeninput::Controls keys(15000,30,1500);
  keys.begin(0,true);
  hike::Menu menu;
  menu.page=Page::Track;
  auto down=[&](bool b,unsigned t) { return press(menu,keys.poll(false,b,t)); };
  TEST_ASSERT_TRUE(down(true,10)==Id::None);
  TEST_ASSERT_TRUE(down(true,41)==Id::None && keys.active());
  TEST_ASSERT_TRUE(down(true,1800)==Id::None);
  TEST_ASSERT_TRUE(down(false,1810)==Id::None);
  TEST_ASSERT_TRUE(down(false,1841)==Id::None);
  TEST_ASSERT_TRUE(down(true,1900)==Id::None);
  TEST_ASSERT_TRUE(down(true,1930)==Id::None);
  TEST_ASSERT_TRUE(down(true,3430)==Id::Zoom);
  TEST_ASSERT_TRUE(down(false,3450)==Id::None);
  TEST_ASSERT_TRUE(down(false,3480)==Id::None);
  TEST_ASSERT_EQUAL(2,menu.zoom);
  TEST_ASSERT_TRUE(press(menu,Button::B_SHORT)==Id::Next);
  TEST_ASSERT_TRUE(press(menu,Button::A_LONG)==Id::Home);
}

void edit_open_scroll_cancel_external_change() {
  options::Values values;
  options::Editor e;
  uint8_t row=0;
  auto input=[&](Button k) {
    const auto before=e;
    const auto original=row;
    TEST_ASSERT_TRUE(e.input(k,row,values)==options::Action::Stay);
    return edit(before,e,original!=row);
  };
  TEST_ASSERT_TRUE(input(Button::B_SHORT)==Id::Next);
  TEST_ASSERT_TRUE(input(Button::A_SHORT)==Id::Open);
  TEST_ASSERT_TRUE(input(Button::B_SHORT)==Id::Next);
  TEST_ASSERT_TRUE(input(Button::B_LONG)==Id::Back);
  TEST_ASSERT_TRUE(input(Button::A_SHORT)==Id::Open);
  values.sound=2;
  TEST_ASSERT_TRUE(input(Button::A_SHORT)==Id::None);
}

void recent_marks_sound_like_other_pages() {
  hike::Menu menu;
  menu.page=Page::Return;
  for (uint8_t i=0;i<marks::Recent::capacity;++i) menu.recent.entries[i].id=12-i;
  for (uint8_t i=0;i<=marks::Recent::capacity;++i) {
    const auto before=menu;
    const auto command=menu.input(Button::B_SHORT,hike::ACTIVE);
    const auto cue=polimer_sounds::navigation(before,menu,Button::B_SHORT,command);
    TEST_ASSERT_TRUE(cue==Id::Next);
    if (i<marks::Recent::capacity) {
      TEST_ASSERT_TRUE(menu.page==Page::MarkRoute);
      TEST_ASSERT_EQUAL(12-i,menu.recent.current().id);
      TEST_ASSERT_TRUE(polimer_sounds::navigation(menu,menu,Button::B_SHORT,command)==Id::None);
    } else TEST_ASSERT_TRUE(menu.page==Page::Path);
    for (uint8_t mode=0;mode<=2;++mode) {
      Player player;
      player.request(cue,mode,0);
      TEST_ASSERT_EQUAL(mode==0,player.busy());
      TEST_ASSERT_EQUAL(mode==0?22:0,player.remaining(0));
      TEST_ASSERT_EQUAL(0,player.rgb());
    }
  }
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(every_tone_gap_and_end_across_rollover);
  RUN_TEST(selected_variants_and_late_tick);
  RUN_TEST(missed_short_gap_does_not_merge_tones);
  RUN_TEST(modes_keep_lights_and_find);
  RUN_TEST(critical_over_low_sd_first_no_button_queue);
  RUN_TEST(menu_confirm_only_after_commit);
  RUN_TEST(wake_hold_and_release);
  RUN_TEST(recent_marks_sound_like_other_pages);
  RUN_TEST(edit_open_scroll_cancel_external_change);
  return UNITY_END();
}
