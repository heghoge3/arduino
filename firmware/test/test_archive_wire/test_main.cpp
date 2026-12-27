#ifndef ARDUINO
#include "current_sync.h"
#include <unity.h>
#include "../../src/archive_sync.h"
#include <vector>

using namespace archivesync;
using Bytes = std::vector<uint8_t>;
namespace {
hike::State current;
Job job;
uint32_t faultAt;
unsigned reads, verifies, deletions;
bool mounted, congested;
Bytes reply;

bool capture(const uint8_t* p, size_t n) {
  reply.assign(p, p + n);
  return !congested;
}

bool request(uint8_t op, uint32_t id, uint32_t arg, uint32_t token = 0x12345678) {
  uint8_t p[15] = {2, 0x20, op};
  put32(p + 3, token);
  put32(p + 7, id);
  put32(p + 11, arg);
  return job.accept(p, sizeof(p), 77);
}
}

namespace storage {
bool sdOk() { return mounted; }
bool archiveInfo(uint32_t id, const hike::State&, ArchiveEntry& out) {
  if (id != 42) return false;
  out.id = 42;
  out.state = 1;
  out.endedAt = 999;
  out.revision = 8;
  out.pointCount = 33;
  out.markCount = 1;
  return true;
}
ArchiveEntry nextArchive(uint32_t after, const hike::State& h) {
  ArchiveEntry row;
  if (after < 42) archiveInfo(42, h, row);
  row.lowSpace = 2;
  return row;
}
size_t archiveRead(const ArchiveEntry& row, uint32_t index, uint8_t* out, size_t cap) {
  ++reads;
  if (index == faultAt || index >= 34 || cap < 51) return 0;
  bool mark = index >= row.pointCount;
  size_t size = mark ? 18 : 51;
  memset(out, 0, size);
  out[0] = 2;
  out[1] = mark ? 4 : 5;
  out[2] = index;
  return size;
}
bool verifyArchive(uint32_t id, uint32_t revision, const hike::State&) {
  ++verifies;
  return id == 42 && revision == 8;
}
bool deleteArchive(uint32_t id, uint32_t revision) {
  ++deletions;
  return id == 42 && revision == 8;
}
}

void setUp() {
  current = hike::State{};
  current.id = 55;
  current.phase = hike::ACTIVE;
  hike::seal(current);
  job = Job{};
  mounted = true;
  faultAt = UINT32_MAX;
  congested = false;
  reads = verifies = deletions = 0;
  reply.clear();
}
void tearDown() {}

void commands_are_strict() {
  uint8_t p[16] = {2, 0x20, LIST, 1};
  TEST_ASSERT_FALSE(job.accept(p, 14, 77));
  TEST_ASSERT_FALSE(job.accept(p, 16, 77));
  TEST_ASSERT_FALSE(request(LIST, 0, 0, 0));
  TEST_ASSERT_FALSE(request(LIST, 0, 1));
  TEST_ASSERT_FALSE(request(PAGE, 0, 1));
  TEST_ASSERT_FALSE(request(DONE, 42, 0));
  TEST_ASSERT_FALSE(request(VERIFIED, 42, 0));
  TEST_ASSERT_FALSE(request(DELETE_HIKE, 0, 8));
  TEST_ASSERT_FALSE(job.active());
}

void list_exclusive_cursor_and_distinct_error() {
  TEST_ASSERT_TRUE(request(LIST, 0, 0));
  job.pump(current, capture);
  uint8_t expected[] = {2,12,1,120,86,52,18,42,0,0,0,1,231,3,0,0,8,0,0,0,33,0,0,0,1,0,0,0,2};
  TEST_ASSERT_EQUAL(29, reply.size());
  TEST_ASSERT_EQUAL_MEMORY(expected, reply.data(), sizeof(expected));
  TEST_ASSERT_FALSE(job.active());
  request(LIST, 42, 0);
  job.pump(current, capture);
  TEST_ASSERT_EQUAL(0, reply[11]);
  TEST_ASSERT_EQUAL(0, get32(reply.data() + 7));
  mounted = false;
  request(LIST, 0, 0);
  job.pump(current, capture);
  TEST_ASSERT_EQUAL(29, reply.size());
  TEST_ASSERT_EQUAL(4, reply[11]);
}

void checkDone(uint32_t start, uint8_t count, uint32_t crc, uint8_t error) {
  job.pump(current, capture);
  TEST_ASSERT_EQUAL(21, reply.size());
  TEST_ASSERT_EQUAL(DONE, reply[2]);
  TEST_ASSERT_EQUAL(start, get32(reply.data() + 11));
  TEST_ASSERT_EQUAL(count, reply[15]);
  TEST_ASSERT_EQUAL_HEX32(crc, get32(reply.data() + 16));
  TEST_ASSERT_EQUAL(error, reply[20]);
  TEST_ASSERT_FALSE(job.active());
}

void page_size_and_crc_ignore_ble_backpressure() {
  TEST_ASSERT_TRUE(request(PAGE, 42, 0));
  congested = true;
  job.pump(current, capture);
  congested = false;
  for (uint32_t i = 0; i < 32; ++i) {
    job.pump(current, capture);
    TEST_ASSERT_EQUAL(66, reply.size());
    TEST_ASSERT_EQUAL(PAGE, reply[2]);
    TEST_ASSERT_EQUAL(i, get32(reply.data() + 11));
    TEST_ASSERT_EQUAL(5, reply[16]);
  }
  TEST_ASSERT_EQUAL(32, reads);
  // Golden CRCs computed independently with zlib.crc32 over the raw packets.
  checkDone(0, 32, 0x89283d57, 0);
  request(PAGE, 42, 32);
  job.pump(current, capture);
  TEST_ASSERT_EQUAL(5, reply[16]);
  job.pump(current, capture);
  TEST_ASSERT_EQUAL(4, reply[16]);
  TEST_ASSERT_EQUAL(33, reply.size());
  checkDone(32, 2, 0x4708969f, 0);
}

void no_false_completion_on_read_failure_or_bad_offset() {
  faultAt = 2;
  request(PAGE, 42, 0);
  job.pump(current, capture);
  job.pump(current, capture);
  checkDone(0, 2, 0x552c196f, 1);
  request(PAGE, 42, UINT32_MAX);
  checkDone(UINT32_MAX, 0, 0, 1);
  request(PAGE, 55, 0);
  checkDone(0, 0, 0, 1);
}

void cancellation_and_retry_replace_partial_page() {
  request(PAGE, 42, 0);
  job.pump(current, capture);
  TEST_ASSERT_TRUE(job.belongsTo(77));
  TEST_ASSERT_FALSE(job.belongsTo(78));
  request(PAGE, 42, 0, 44);
  job.pump(current, capture);
  TEST_ASSERT_EQUAL(44, get32(reply.data() + 3));
  TEST_ASSERT_EQUAL(0, get32(reply.data() + 11));
  job.cancel();
  job.pump(current, capture);
  TEST_ASSERT_EQUAL(2, reads);
  TEST_ASSERT_FALSE(job.active());
}

void mutation_result_is_retried_without_repeating_the_write() {
  request(VERIFIED, 42, 8);
  congested = true;
  job.pump(current, capture);
  TEST_ASSERT_TRUE(job.active());
  congested = false;
  job.pump(current, capture);
  TEST_ASSERT_EQUAL(1, verifies);
  TEST_ASSERT_EQUAL(12, reply.size());
  TEST_ASSERT_EQUAL(0, reply[11]);
  request(VERIFIED, 42, 9);
  job.pump(current, capture);
  TEST_ASSERT_EQUAL(1, reply[11]);
  for (uint32_t phase : {hike::ACTIVE, hike::RECOVERY, hike::ENDED}) {
    current.phase = phase;
    hike::seal(current);
    request(DELETE_HIKE, current.id, 8);
    job.pump(current, capture);
    TEST_ASSERT_EQUAL(1, reply[11]);
  }
  TEST_ASSERT_EQUAL(0, deletions);
  request(DELETE_HIKE, 42, 8);
  job.pump(current, capture);
  TEST_ASSERT_EQUAL(1, deletions);
  TEST_ASSERT_EQUAL(0, reply[11]);
}

void legacy_snapshot_never_certifies_an_incomplete_batch() {
  const uint8_t bytes[] = {2, 5};
  for (uint8_t what : {proto::CMD_SYNC_TRACK, proto::CMD_SYNC_MARKS}) {
    SyncJob seekFailure;
    seekFailure.what = what;
    seekFailure.idx = UINT32_MAX;
    seekFailure.checkSnapshot(true);
    TEST_ASSERT_EQUAL_UINT32(UINT32_MAX, seekFailure.doneCount());

    SyncJob partial;
    partial.what = what;
    partial.end = 3;
    partial.checkSnapshot(true);
    congested = true;
    TEST_ASSERT_FALSE(partial.push(bytes, 2, capture));
    TEST_ASSERT_EQUAL(0, partial.idx);
    congested = false;
    TEST_ASSERT_TRUE(partial.push(bytes, 2, capture));
    TEST_ASSERT_EQUAL(1, partial.idx);
    TEST_ASSERT_EQUAL(1, partial.doneCount());
    TEST_ASSERT_FALSE(partial.push(bytes, 0, capture));
    TEST_ASSERT_EQUAL(3, partial.idx);
    TEST_ASSERT_EQUAL_UINT32(UINT32_MAX, partial.doneCount());

    SyncJob damaged;
    damaged.what = what;
    damaged.checkSnapshot(false);
    TEST_ASSERT_EQUAL_UINT32(UINT32_MAX, damaged.doneCount());
  }
  SyncJob logs;
  logs.what = proto::CMD_SYNC_LOG;
  TEST_ASSERT_TRUE(logs.push(bytes, 0, capture));
  TEST_ASSERT_EQUAL(1, logs.idx);
  TEST_ASSERT_EQUAL(0, logs.doneCount());
}

void diagnostic_pages_allow_finish_and_respect_backpressure() {
  const uint8_t bytes[] = {2, proto::MSG_LOG};
  SyncJob logs;
  logs.active = true;
  logs.what = proto::CMD_SYNC_LOG;
  logs.end = 6560;
  logs.logLimit = proto::MAX_LOG_PAGE;
  TEST_ASSERT_FALSE(logs.blocksChange(true));
  TEST_ASSERT_TRUE(logs.blocksChange(false));
  TEST_ASSERT_TRUE(logs.push(bytes, 0, capture));  // unreadable slot
  congested = true;
  TEST_ASSERT_FALSE(logs.push(bytes, sizeof(bytes), capture));
  TEST_ASSERT_EQUAL(1, logs.idx);
  congested = false;
  while (logs.idx < logs.end) TEST_ASSERT_TRUE(logs.push(bytes, sizeof(bytes), capture));
  TEST_ASSERT_EQUAL(64, logs.doneCount());
  TEST_ASSERT_EQUAL(65, logs.idx);
  logs.logLimit = 0;
  TEST_ASSERT_FALSE(logs.blocksChange(true));
  for (uint8_t what : {proto::CMD_SYNC_TRACK, proto::CMD_SYNC_MARKS}) {
    logs.what = what;
    TEST_ASSERT_TRUE(logs.blocksChange(true));
    logs.active = false;
    TEST_ASSERT_FALSE(logs.blocksChange(true));
    logs.active = true;
  }
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(commands_are_strict);
  RUN_TEST(list_exclusive_cursor_and_distinct_error);
  RUN_TEST(page_size_and_crc_ignore_ble_backpressure);
  RUN_TEST(no_false_completion_on_read_failure_or_bad_offset);
  RUN_TEST(cancellation_and_retry_replace_partial_page);
  RUN_TEST(mutation_result_is_retried_without_repeating_the_write);
  RUN_TEST(legacy_snapshot_never_certifies_an_incomplete_batch);
  RUN_TEST(diagnostic_pages_allow_finish_and_respect_backpressure);
  return UNITY_END();
}
#endif
