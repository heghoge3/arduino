#include <unity.h>
#include "hike_target.h"

using hike::TargetRecord;
using hike::State;

void setUp() {}
void tearDown() {}

constexpr uint8_t active[] = {
  0x02, 0x21, 0x44, 0x33, 0x22, 0x11, 0x07, 0x00, 0x00, 0x00, 0x01,
  0x07, 0x2c, 0xdb, 0x20, 0x2e, 0xfd, 0x69, 0xb6
};

struct Store {
  TargetRecord pending{}, current{};
  size_t writes = 0;
  bool failWrite = false, failRead = false, corrupt = false;
  TargetRecord& item(const char* key) {
    return !strcmp(key, "navActive") ? current : pending;
  }
  size_t putBytes(const char* key, const void* src, size_t len) {
    ++writes;
    if (failWrite) return 0;
    memcpy(&item(key), src, len);
    if (corrupt) ++item(key).position.lat7;
    return len;
  }
  size_t getBytesLength(const char* key) {
    return item(key).revision ? sizeof(TargetRecord) : 0;
  }
  size_t getBytes(const char* key, void* dst, size_t len) {
    if (failRead) return 0;
    memcpy(dst, &item(key), len);
    return len;
  }
};

State state(uint32_t phase) {
  State s{};
  s.id = phase == hike::IDLE ? 0 : 0x11223344;
  s.phase = phase;
  s.revision = 7;
  hike::seal(s);
  return s;
}

void wire_vectors_and_rejections() {
  proto::Command c;
  TEST_ASSERT_EQUAL(proto::ACK_OK, proto::decodeCommand(active, sizeof(active), c));
  TEST_ASSERT_EQUAL(proto::CMD_ACTIVE_TARGET, c.code);
  TEST_ASSERT_EQUAL_UINT32(0x11223344, c.time);
  TEST_ASSERT_EQUAL(7, c.revision);
  TEST_ASSERT_EQUAL_INT32(551234567, c.lat7);
  TEST_ASSERT_EQUAL_INT32(-1234567890, c.lon7);
  uint8_t bytes[sizeof(active) + 1]{};
  memcpy(bytes, active, sizeof(active));
  for (size_t len = 2; len <= sizeof(bytes); ++len) {
    if (len != sizeof(active)) TEST_ASSERT_EQUAL(proto::ACK_BAD_ARGS, proto::decodeCommand(bytes, len, c));
  }
  auto decode = [&]() { return proto::decodeCommand(bytes, sizeof(active), c); };
  bytes[10] = 2;
  TEST_ASSERT_EQUAL(proto::ACK_BAD_ARGS, decode());
  bytes[10] = 0;
  TEST_ASSERT_EQUAL(proto::ACK_BAD_ARGS, decode());
  memset(bytes + 11, 0, 8);
  TEST_ASSERT_EQUAL(proto::ACK_OK, decode());
  bytes[10] = 1;
  TEST_ASSERT_EQUAL(proto::ACK_OK, decode());
  bytes[14] = 0x7f;
  TEST_ASSERT_EQUAL(proto::ACK_BAD_ARGS, decode());
  bytes[14] = 0;
  bytes[18] = 0x80;
  TEST_ASSERT_EQUAL(proto::ACK_BAD_ARGS, decode());
  bytes[18] = 0;
  bytes[6] = 0;
  TEST_ASSERT_EQUAL(proto::ACK_BAD_ARGS, decode());
  bytes[6] = 7;
  memset(bytes + 2, 0, 4);
  TEST_ASSERT_EQUAL(proto::ACK_BAD_ARGS, decode());
  bytes[1] = proto::CMD_HIKE_TARGET;
  TEST_ASSERT_EQUAL(proto::ACK_OK, decode());  // idle ID remains zero
}

void active_target_does_not_change_revision_or_pending_goal() {
  Store prefs;
  proto::Command c;
  proto::decodeCommand(active, sizeof(active), c);
  TargetRecord pending{17, 4, {13, 14}, 1}, current;
  const auto original = pending;
  auto s = state(hike::ACTIVE);
  const auto old = s;
  auto apply = [&]() { return hike::applyTarget(prefs, s, c, pending, current); };
  TEST_ASSERT_EQUAL(proto::ACK_OK, apply());
  TEST_ASSERT_EQUAL_INT32(551234567, current.position.lat7);
  TEST_ASSERT_TRUE(current == prefs.current && pending == original);
  TEST_ASSERT_EQUAL(proto::ACK_OK, apply());
  TEST_ASSERT_EQUAL(1, prefs.writes);
  c.lat7 = c.lon7 = 0;
  TEST_ASSERT_EQUAL(proto::ACK_OK, apply());
  TEST_ASSERT_TRUE(current.enabled);
  c.flag = 0;
  TEST_ASSERT_EQUAL(proto::ACK_OK, apply());
  TEST_ASSERT_FALSE(current.enabled);
  TEST_ASSERT_EQUAL(3, prefs.writes);
  TEST_ASSERT_EQUAL_MEMORY(&old, &s, sizeof(s));
}

void retries_recheck_storage_without_republishing_the_target() {
  for (int mode=0;mode<2;++mode) {
    Store prefs;
    auto s=state(mode?hike::ACTIVE:hike::IDLE);
    proto::Command c{};
    c.code=mode?proto::CMD_ACTIVE_TARGET:proto::CMD_HIKE_TARGET;
    c.time=s.id; c.revision=s.revision;
    c.flag=1; c.lat7=610000000; c.lon7=310000000;
    TargetRecord current{},pending{};
    bool changed=false;
    const auto apply=[&](){return hike::applyTarget(prefs,s,c,pending,current,&changed);};
    TEST_ASSERT_EQUAL(proto::ACK_OK,apply());
    TEST_ASSERT_TRUE(changed);
    for (unsigned i=0;i<20;++i) {
      TEST_ASSERT_EQUAL(proto::ACK_OK,apply());
      TEST_ASSERT_FALSE(changed);
    }
    TEST_ASSERT_EQUAL_UINT32(1,prefs.writes);
    prefs.failRead=prefs.failWrite=true;
    TEST_ASSERT_EQUAL(proto::ACK_BUSY,apply()); // RAM equality cannot bypass NVS
    TEST_ASSERT_FALSE(changed);
    prefs.failRead=prefs.failWrite=false;
    ++c.lat7;
    TEST_ASSERT_EQUAL(proto::ACK_OK,apply());
    TEST_ASSERT_TRUE(changed);
    ++c.revision;
    TEST_ASSERT_EQUAL(proto::ACK_BUSY,apply());
    TEST_ASSERT_FALSE(changed);
    --c.revision;
    c.flag=0; c.lat7=c.lon7=0;
    TEST_ASSERT_EQUAL(proto::ACK_OK,apply());
    TEST_ASSERT_TRUE(changed);
    TEST_ASSERT_EQUAL(proto::ACK_OK,apply());
    TEST_ASSERT_FALSE(changed);
  }
}

void phase_hike_and_revision_must_match_each_command() {
  Store prefs;
  proto::Command c;
  proto::decodeCommand(active, sizeof(active), c);
  TargetRecord pending, current;
  auto s = state(hike::ACTIVE);
  auto apply = [&]() { return hike::applyTarget(prefs, s, c, pending, current); };
  ++c.time;
  TEST_ASSERT_EQUAL(proto::ACK_BUSY, apply());
  --c.time;
  ++c.revision;
  TEST_ASSERT_EQUAL(proto::ACK_BUSY, apply());
  --c.revision;
  ++s.checksum;
  TEST_ASSERT_EQUAL(proto::ACK_BUSY, apply());
  for (unsigned phase = hike::IDLE; phase <= hike::ERROR; ++phase) {
    if (phase == hike::ACTIVE) continue;
    s = state(phase);
    c.time = s.id;
    TEST_ASSERT_EQUAL(proto::ACK_BUSY, apply());
  }
  c.code = proto::CMD_HIKE_TARGET;
  s = state(hike::ACTIVE);
  TEST_ASSERT_EQUAL(proto::ACK_BUSY, apply());
  s = state(hike::RECOVERY);
  TEST_ASSERT_EQUAL(proto::ACK_BUSY, apply());
  TEST_ASSERT_EQUAL(0, prefs.writes);
  s = state(hike::ENDED);
  TEST_ASSERT_EQUAL(proto::ACK_OK, apply());
  s = state(hike::IDLE);
  c.time = 0;
  TEST_ASSERT_EQUAL(proto::ACK_OK, apply());
  TEST_ASSERT_TRUE(prefs.pending == pending && pending.enabled);
  TEST_ASSERT_FALSE(current.enabled);
}

void no_success_or_ram_publish_on_failed_nvs_verification() {
  Store prefs;
  proto::Command c;
  proto::decodeCommand(active, sizeof(active), c);
  TargetRecord pending, current;
  const auto s = state(hike::ACTIVE);
  auto apply = [&]() { return hike::applyTarget(prefs, s, c, pending, current); };
  prefs.failWrite = true;
  TEST_ASSERT_EQUAL(proto::ACK_BUSY, apply());
  prefs.failWrite = false;
  prefs.corrupt = true;
  TEST_ASSERT_EQUAL(proto::ACK_BUSY, apply());
  prefs.corrupt = false;
  prefs.failRead = true;
  TEST_ASSERT_EQUAL(proto::ACK_BUSY, apply());
  TEST_ASSERT_FALSE(current.enabled);
  prefs.failRead = false;
  TEST_ASSERT_EQUAL(proto::ACK_OK, apply());
  TEST_ASSERT_TRUE(current.enabled);
  TEST_ASSERT_EQUAL(3, prefs.writes);
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(wire_vectors_and_rejections);
  RUN_TEST(retries_recheck_storage_without_republishing_the_target);
  RUN_TEST(active_target_does_not_change_revision_or_pending_goal);
  RUN_TEST(phase_hike_and_revision_must_match_each_command);
  RUN_TEST(no_success_or_ram_publish_on_failed_nvs_verification);
  return UNITY_END();
}
