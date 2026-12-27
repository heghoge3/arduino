#include <unity.h>
#include <initializer_list>
#include "hike_state.h"
#include "hike_menu.h"

void setUp() {}
void tearDown() {}
using hike::State;
using screeninput::Button;
State idle() { State s; hike::seal(s); return s; }
State active() {
  auto s=idle(); State n;
  hike::transition(s,hike::START,0,1,11,100,50,n);
  return n;
}
void finish_is_separate_from_start_and_idempotent() {
  auto s=active(); State n;
  TEST_ASSERT_EQUAL(proto::ACK_OK,hike::transition(s,hike::FINISH,100,2,12,0,200,n));
  TEST_ASSERT_EQUAL(hike::ENDED,n.phase); TEST_ASSERT_EQUAL(100,n.id); TEST_ASSERT_EQUAL(200,n.endedAt);
  State retry;
  TEST_ASSERT_EQUAL(proto::ACK_OK,hike::transition(n,hike::FINISH,100,2,12,0,300,retry));
  TEST_ASSERT_EQUAL_MEMORY(&n,&retry,sizeof(n));
  TEST_ASSERT_EQUAL(proto::ACK_BUSY,hike::transition(n,hike::RESUME,100,3,13,0,300,retry));
  TEST_ASSERT_EQUAL(proto::ACK_OK,hike::transition(n,hike::START,100,3,13,101,300,retry));
  TEST_ASSERT_EQUAL(101,retry.id); TEST_ASSERT_EQUAL(hike::ACTIVE,retry.phase);
}
void concurrent_start_and_stale_end_cannot_change_another_hike() {
  auto s=idle(); State n,duplicate;
  TEST_ASSERT_EQUAL(proto::ACK_OK,hike::transition(s,hike::START,0,1,11,100,50,n));
  TEST_ASSERT_EQUAL(proto::ACK_BUSY,hike::transition(n,hike::START,0,1,22,101,50,duplicate));
  TEST_ASSERT_EQUAL(proto::ACK_OK,hike::transition(n,hike::START,0,1,11,102,60,duplicate));
  TEST_ASSERT_EQUAL(100,duplicate.id);
  TEST_ASSERT_EQUAL(proto::ACK_BUSY,hike::transition(n,hike::FINISH,99,2,23,0,60,duplicate));
}
void sleep_preserves_active_but_reset_requires_a_decision() {
  auto s=active(); auto warm=hike::afterBoot(s,false);
  TEST_ASSERT_EQUAL_MEMORY(&s,&warm,sizeof(s));
  auto cold=hike::afterBoot(s,true);
  TEST_ASSERT_EQUAL(hike::RECOVERY,cold.phase); TEST_ASSERT_EQUAL(s.id,cold.id);
  State resumed;
  TEST_ASSERT_EQUAL(proto::ACK_OK,hike::transition(cold,hike::RESUME,cold.id,cold.revision,90,0,400,resumed));
  TEST_ASSERT_EQUAL(hike::ACTIVE,resumed.phase); TEST_ASSERT_EQUAL(s.id,resumed.id);
  State ended;
  TEST_ASSERT_EQUAL(proto::ACK_OK,hike::transition(cold,hike::FINISH,cold.id,cold.revision,91,0,400,ended));
  TEST_ASSERT_EQUAL(hike::ENDED,hike::afterBoot(ended,true).phase);
}
void commit_failure_does_not_publish_and_reboot_uses_durable_record() {
  auto s=active(); State ended;
  hike::transition(s,hike::FINISH,s.id,s.revision,42,0,500,ended);
  State disk=s;
  auto read=[&](State& out){out=disk;return true;};
  TEST_ASSERT_FALSE(hike::commit(s,ended,[](const State&){return false;},read));
  TEST_ASSERT_EQUAL(hike::ACTIVE,s.phase);
  TEST_ASSERT_EQUAL(hike::RECOVERY,hike::afterBoot(disk,true).phase);
  // Commit reached NVS, but power/response was lost before the caller could publish.
  auto write=[&](const State& in){disk=in;return true;};
  TEST_ASSERT_FALSE(hike::commit(s,ended,write,[](State&){return false;}));
  TEST_ASSERT_EQUAL(hike::ACTIVE,s.phase);
  auto boot=hike::afterBoot(disk,true);
  TEST_ASSERT_EQUAL(hike::ENDED,boot.phase);
  State retried;
  TEST_ASSERT_EQUAL(proto::ACK_OK,hike::transition(boot,hike::FINISH,100,2,42,0,600,retried));
  TEST_ASSERT_EQUAL(500,retried.endedAt);
}
void recent_interruption_preserves_hike_and_requires_trusted_time() {
  const auto s=active();
  TEST_ASSERT_TRUE(hike::canAutoResume(s,3799,200,true));
  TEST_ASSERT_FALSE(hike::canAutoResume(s,3800,200,true));
  TEST_ASSERT_FALSE(hike::canAutoResume(s,199,200,true));
  TEST_ASSERT_FALSE(hike::canAutoResume(s,250,0,true));
  TEST_ASSERT_FALSE(hike::canAutoResume(s,250,200,false));
  auto resumed=hike::afterBoot(s,true,true);
  TEST_ASSERT_TRUE(hike::valid(resumed));
  TEST_ASSERT_EQUAL(hike::ACTIVE,resumed.phase);
  TEST_ASSERT_EQUAL(s.id,resumed.id);
  TEST_ASSERT_EQUAL(s.revision+1,resumed.revision);
  auto deliberatelyOff=hike::afterBoot(s,true);
  TEST_ASSERT_FALSE(hike::canAutoResume(deliberatelyOff,250,200,true));
}
void corrupt_metadata_is_not_an_empty_hike() {
  auto s=active(); s.id++;
  TEST_ASSERT_FALSE(hike::valid(s));
  TEST_ASSERT_FALSE(hike::replay(s,s.action,s.expectedId,s.expectedRevision,s.operation));
  TEST_ASSERT_EQUAL(hike::ERROR,hike::afterBoot(s,true).phase);
  State n;
  TEST_ASSERT_EQUAL(proto::ACK_BAD_ARGS,hike::transition(s,hike::START,s.id,s.revision,9,200,0,n));
}
using hike::Page;
void menu_requires_a_new_hold_and_allows_cancel() {
  hike::Menu menu;
  const auto key=[&](Button b){return menu.input(b,hike::ACTIVE);};
  key(Button::A_SHORT); key(Button::A_SHORT);
  TEST_ASSERT_EQUAL(Page::Hike,menu.page);
  TEST_ASSERT_EQUAL(Button::HIKE_PAUSE,key(Button::A_SHORT));
  key(Button::B_SHORT); // choose finish, no command
  key(Button::A_SHORT);
  TEST_ASSERT_EQUAL(Page::Finish,menu.page);
  TEST_ASSERT_TRUE(menu.confirming());
  TEST_ASSERT_EQUAL(Button::NONE,key(Button::B_SHORT));
  key(Button::A_SHORT);
  TEST_ASSERT_EQUAL(Page::Hike,menu.page);
  TEST_ASSERT_FALSE(menu.confirming());
  key(Button::B_SHORT); key(Button::A_SHORT);
  TEST_ASSERT_EQUAL(Button::HIKE_FINISH,key(Button::B_LONG));
  TEST_ASSERT_EQUAL(Button::NONE,key(Button::B_LONG));
  TEST_ASSERT_FALSE(menu.confirming());
  menu.page=Page::Finish;
  menu.home(); // timeout / state changed on phone
  TEST_ASSERT_EQUAL(Button::NONE,key(Button::B_LONG));
}

void hike_commands_depend_on_phase_and_confirmation() {
  for (auto phase : {hike::IDLE,hike::ENDED,hike::ERROR,hike::RECOVERY}) {
    hike::Menu menu;
    for (int i=0;i<3;++i) TEST_ASSERT_EQUAL(Button::NONE,menu.input(Button::A_SHORT,phase));
    if (phase==hike::ERROR) {
      TEST_ASSERT_EQUAL(Page::Checks,menu.page);
      TEST_ASSERT_FALSE(menu.confirming());
    } else {
      TEST_ASSERT_TRUE(menu.confirming());
      TEST_ASSERT_EQUAL(phase==hike::RECOVERY ? Button::HIKE_RESUME : Button::HIKE_START,
                        menu.input(Button::B_LONG,phase));
    }
    menu.page=Page::Finish;
    TEST_ASSERT_EQUAL(phase==hike::RECOVERY ? Button::HIKE_FINISH : Button::NONE,
                      menu.input(Button::B_LONG,phase));
  }
  hike::Menu m;
  m.page=Page::Start;
  TEST_ASSERT_EQUAL(Button::NONE,m.input(Button::B_LONG,hike::ACTIVE));
  m.page=Page::PowerKeep;
  TEST_ASSERT_EQUAL(Button::NONE,m.input(Button::B_LONG,hike::ACTIVE));
  m.powerAvailable=true;
  m.page=Page::PowerKeep;
  TEST_ASSERT_EQUAL(Button::POWER_OPEN,m.input(Button::B_LONG,hike::ACTIVE));
  m.page=Page::PowerEnd;
  TEST_ASSERT_EQUAL(Button::POWER_FINISH,m.input(Button::B_LONG,hike::RECOVERY));
}

void short_browsing_cannot_pair_or_finish_and_up_hold_returns_home() {
  for (auto phase : {hike::IDLE,hike::ACTIVE,hike::ENDED,hike::RECOVERY,hike::ERROR}) {
    hike::Menu menu;
    menu.menu(phase);
    for (int i=0;i<menu.count(phase);++i) {
      menu.selected=i;
      const Page item=menu.item(i,phase);
      TEST_ASSERT_EQUAL(Button::NONE,menu.input(Button::A_SHORT,phase));
      TEST_ASSERT_EQUAL(item,menu.page);
      if (item==Page::Home) break;
      for (int j=0;j<5;++j) TEST_ASSERT_EQUAL(Button::NONE,menu.input(Button::B_SHORT,phase));
      TEST_ASSERT_EQUAL(Button::NONE,menu.input(Button::A_LONG,phase));
      TEST_ASSERT_EQUAL(Page::Home,menu.page);
      menu.input(Button::A_SHORT,phase);
    }
  }
  hike::Menu menu;
  menu.page=Page::Phone;
  TEST_ASSERT_EQUAL(Button::NONE,menu.input(Button::B_SHORT,hike::ACTIVE));
  TEST_ASSERT_EQUAL(Page::Pair,menu.page);
  TEST_ASSERT_EQUAL(Button::PAIR,menu.input(Button::B_LONG,hike::ACTIVE));
  TEST_ASSERT_EQUAL(Page::Phone,menu.page);
}

void data_pages_return_to_their_section() {
  for (auto group : {Page::Weather,Page::Path,Page::Gps,Page::Checks}) {
    hike::Menu m;
    m.page=group;
    const unsigned count=group==Page::Checks ? 4 : group==Page::Gps ? 2 : 3;
    for (unsigned i=0;i<count;++i) {
      const Page next=m.next();
      TEST_ASSERT_EQUAL(Button::NONE,m.input(Button::B_SHORT,hike::ACTIVE));
      TEST_ASSERT_EQUAL(next,m.page);
      TEST_ASSERT_EQUAL(i+1==count,m.page==group);
      auto copy=m;
      copy.input(Button::A_SHORT,hike::ACTIVE);
      TEST_ASSERT_EQUAL(Page::List,copy.page);
      TEST_ASSERT_EQUAL(group,copy.item(copy.selected,hike::ACTIVE));
    }
  }
}
void target_page_is_optional_and_keeps_the_same_compass_session() {
  hike::Menu m;
  m.page=Page::Path;
  TEST_ASSERT_FALSE(m.usesCompass());
  m.input(Button::B_SHORT,hike::ACTIVE);
  TEST_ASSERT_EQUAL(Page::Track,m.page);
  TEST_ASSERT_EQUAL(Page::Return,m.next());
  m.hasTarget=true;
  for (auto page : {Page::Track,Page::Target,Page::Return}) {
    TEST_ASSERT_EQUAL(page,m.page);
    TEST_ASSERT_TRUE(m.usesCompass());
    TEST_ASSERT_TRUE(m.navigationPage());
    auto copy=m;
    copy.input(Button::A_SHORT,hike::ACTIVE);
    TEST_ASSERT_FALSE(copy.usesCompass());
    TEST_ASSERT_EQUAL(Page::Path,copy.item(copy.selected,hike::ACTIVE));
    m.input(Button::B_SHORT,hike::ACTIVE);
  }
  TEST_ASSERT_EQUAL(Page::Path,m.page);
  TEST_ASSERT_FALSE(m.usesCompass());
  m.page=Page::Compass;
  TEST_ASSERT_TRUE(m.usesCompass());
  TEST_ASSERT_FALSE(m.navigationPage());
}
void lifecycle_wire_vectors_and_reject_truncation() {
  const uint8_t command[]={2,0x1c,2,100,0,0,0,7,0,0,0,44,0,0,0};
  proto::Command c{};
  TEST_ASSERT_EQUAL(proto::ACK_OK,proto::decodeCommand(command,sizeof(command),c));
  TEST_ASSERT_EQUAL(2,c.flag); TEST_ASSERT_EQUAL(100,c.time); TEST_ASSERT_EQUAL(7,c.revision); TEST_ASSERT_EQUAL(44,c.operation);
  for (size_t n=2;n<sizeof(command);n++) TEST_ASSERT_NOT_EQUAL(proto::ACK_OK,proto::decodeCommand(command,n,c));
  uint8_t bytes[20];
  const uint8_t expected[]={2,0xb,3,255,8,0,0,0,100,0,0,0,200,0,0,0,44,0,0,0};
  TEST_ASSERT_EQUAL(20,proto::encodeHikeState(3,255,8,100,200,44,bytes,sizeof(bytes)));
  TEST_ASSERT_EQUAL_MEMORY(expected,bytes,20);
}
void mark_requires_a_new_long_press_during_active_recording() {
  hike::Menu m;
  m.recording = true;
  auto press = [&](Button key) { return m.input(key, hike::ACTIVE); };
  TEST_ASSERT_EQUAL(Button::NONE, press(Button::A_SHORT));
  TEST_ASSERT_EQUAL(Page::Hike, m.item(0, hike::ACTIVE));
  TEST_ASSERT_EQUAL(Page::Mark, m.item(1, hike::ACTIVE));
  TEST_ASSERT_EQUAL(Page::Path, m.item(2, hike::ACTIVE));
  TEST_ASSERT_EQUAL(Button::NONE, press(Button::B_SHORT));
  TEST_ASSERT_EQUAL(Button::NONE, press(Button::A_SHORT));
  TEST_ASSERT_TRUE(m.confirming());
  TEST_ASSERT_EQUAL(Button::NONE, press(Button::B_SHORT));
  TEST_ASSERT_EQUAL(Button::NONE, press(Button::A_SHORT));
  TEST_ASSERT_EQUAL(Page::List, m.page);
  TEST_ASSERT_EQUAL(Page::Mark, m.item(m.selected, hike::ACTIVE));
  TEST_ASSERT_EQUAL(Button::NONE, press(Button::A_SHORT));
  TEST_ASSERT_EQUAL(Button::HIKE_MARK, press(Button::B_LONG));
  TEST_ASSERT_EQUAL(Page::Home, m.page);
  TEST_ASSERT_EQUAL(Button::NONE, press(Button::B_LONG));
  for (auto phase : {hike::IDLE, hike::ENDED, hike::RECOVERY, hike::ERROR, hike::ACTIVE}) {
    m.page=Page::List;
    m.recording=phase!=hike::ACTIVE;
    TEST_ASSERT_EQUAL(Page::Path, m.item(1, phase));
    m.page=Page::Mark;
    TEST_ASSERT_EQUAL(Button::NONE,m.input(Button::B_LONG,phase));
  }
  m.page=Page::MarkResult;
  TEST_ASSERT_EQUAL(Button::NONE, press(Button::B_SHORT));
  TEST_ASSERT_EQUAL(Page::Home, m.page);
}

int main(int,char**) {
  UNITY_BEGIN();
  RUN_TEST(finish_is_separate_from_start_and_idempotent);
  RUN_TEST(concurrent_start_and_stale_end_cannot_change_another_hike);
  RUN_TEST(sleep_preserves_active_but_reset_requires_a_decision);
  RUN_TEST(commit_failure_does_not_publish_and_reboot_uses_durable_record);
  RUN_TEST(recent_interruption_preserves_hike_and_requires_trusted_time);
  RUN_TEST(corrupt_metadata_is_not_an_empty_hike);
  RUN_TEST(hike_commands_depend_on_phase_and_confirmation);
  RUN_TEST(short_browsing_cannot_pair_or_finish_and_up_hold_returns_home);
  RUN_TEST(data_pages_return_to_their_section);
  RUN_TEST(target_page_is_optional_and_keeps_the_same_compass_session);
  RUN_TEST(menu_requires_a_new_hold_and_allows_cancel);
  RUN_TEST(mark_requires_a_new_long_press_during_active_recording);
  RUN_TEST(lifecycle_wire_vectors_and_reject_truncation);
  return UNITY_END();
}
