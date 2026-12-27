#include <unity.h>
#include "hike_marks.h"

using marks::Status;
using marks::RECORD;

void setUp() {}
void tearDown() {}

struct Position {
  bool gpsOn = true, fix = true, haveLat = true;
  uint8_t src = 1;
  bool spoof = false, recovering = false;
  double lat = 61.12345677, lon = -12.00000006;
};

void only_current_accepted_gps_is_geotagged() {
  Position n;
  proto::Mark m{};
  TEST_ASSERT_TRUE(marks::setPosition(m, n, true));
  TEST_ASSERT_EQUAL_INT32(611234568, m.lat7);
  TEST_ASSERT_EQUAL_INT32(-120000001, m.lon7);
  TEST_ASSERT_FALSE(marks::setPosition(m, n, false));
  TEST_ASSERT_EQUAL(0, m.lat7);
  TEST_ASSERT_EQUAL(0, m.lon7);
  for (int i = 0; i < 10; ++i) {
    Position bad;
    if (i == 0) bad.gpsOn = false;
    if (i == 1) bad.fix = false;
    if (i == 2) bad.haveLat = false;
    if (i == 3) bad.src = 2;
    if (i == 4) bad.src = 4;
    if (i == 5) bad.spoof = true;
    if (i == 6) bad.recovering = true;
    if (i == 7) bad.lat = NAN;
    if (i == 8) bad.lon = 180.00001;
    if (i == 9) bad.lat = -90.00001;
    TEST_ASSERT_FALSE(marks::setPosition(m, bad, true));
  }
  n.lat = 0;
  TEST_ASSERT_TRUE(marks::setPosition(m, n, true));
  n.lon = 0;
  TEST_ASSERT_FALSE(marks::setPosition(m, n, true));
}

void complete_csv_with_quotes_and_absent_coordinates() {
  const char* utc = "2026-12-28T15:00:00Z";
  char line[marks::CSV_CAP];
  proto::Mark m{};
  m.id = UINT16_MAX;
  m.type = 6;
  m.lat7 = -900000000;
  m.lon7 = -1800000000;
  m.textLen = proto::MAX_TEXT;
  memset(m.text, '"', m.textLen);
  size_t len = marks::csvLine(m, utc, line, sizeof(line));
  TEST_ASSERT_GREATER_THAN(160, len);
  TEST_ASSERT_EQUAL(strlen(line), len);
  TEST_ASSERT_NOT_NULL(strstr(line, ",65535,6,\""));
  TEST_ASSERT_NOT_NULL(strstr(line, ",-90.0000000,-180.0000000\r\n"));
  size_t quotes = 0;
  for (size_t i = 0; i < len; ++i) quotes += line[i] == '"';
  TEST_ASSERT_EQUAL(2 * m.textLen + 2, quotes);
  TEST_ASSERT_EQUAL(0, marks::csvLine(m, utc, line, len));
  memcpy(m.text, "A,\nB\r\0\"C", 8);
  m.textLen = 8;
  m.lat7 = m.lon7 = 0;
  TEST_ASSERT_NOT_EQUAL(0, marks::csvLine(m, utc, line, sizeof(line)));
  TEST_ASSERT_EQUAL_STRING("2026-12-28T15:00:00Z,65535,6,\"A, B  \"\"C\",,\r\n", line);
  TEST_ASSERT_EQUAL('\n', m.text[2]);
}

void broken_history_or_exhausted_ids_never_wrap() {
  marks::Journal j;
  TEST_ASSERT_EQUAL(0, j.next());
  j.open(12, 12, false);
  TEST_ASSERT_EQUAL(0, j.next());
  TEST_ASSERT_TRUE(j.fault);
  j.open(12, 11, true);
  TEST_ASSERT_EQUAL(0, j.next());
  j.open(12, UINT16_MAX - 1, true);
  TEST_ASSERT_EQUAL(UINT16_MAX, j.next());
  TEST_ASSERT_TRUE(j.commit(true, false) == Status::Stored);
  TEST_ASSERT_EQUAL(0, j.next());
  TEST_ASSERT_TRUE(j.commit(true, true) == Status::Limit);
  TEST_ASSERT_FALSE(j.fault);
  TEST_ASSERT_EQUAL(13, j.total);
  TEST_ASSERT_EQUAL(0, j.cached);
}

void psram_tail_preserves_indices_after_reboot_and_wrap() {
  marks::Journal j;
  j.open(75, 75, true);
  TEST_ASSERT_EQUAL(76, j.next());
  TEST_ASSERT_TRUE(j.commit(true, true) == Status::Stored);
  TEST_ASSERT_TRUE(j.commit(false, true) == Status::Volatile);
  TEST_ASSERT_EQUAL(75, j.firstInRam(2));
  TEST_ASSERT_TRUE(j.commit(true, true) == Status::Volatile);
  TEST_ASSERT_EQUAL(76, j.disk);
  TEST_ASSERT_EQUAL(78, j.total);
  TEST_ASSERT_EQUAL(76, j.firstInRam(2));
  TEST_ASSERT_TRUE(j.fault);
  j.open(75, 75, true);
  TEST_ASSERT_TRUE(j.commit(false, false) == Status::Failed);
  TEST_ASSERT_EQUAL(75, j.total);
  TEST_ASSERT_EQUAL(0, j.cached);
  TEST_ASSERT_EQUAL(75, j.firstInRam(200));
  TEST_ASSERT_FALSE((marks::Result{Status::Volatile, 5, true}).stored());
  TEST_ASSERT_TRUE((marks::Result{Status::CsvWarning, 5, false}).stored());
}

struct MockFile {
  enum Fault { None, NoWrite, Truncated, NoRead, NoSeek, ShortRead, Corrupt, WrongEnd };
  Fault fault = None;
  size_t bytes = RECORD;
  bool flushed = false, closed = false, writing = false;
  uint8_t record[RECORD]{};

  explicit operator bool() const {
    return writing ? fault != NoWrite : flushed && closed && fault != NoRead;
  }
  size_t size() { return bytes + (!writing && fault == WrongEnd); }
  size_t write(const uint8_t* src, size_t n) {
    if (fault == Truncated) --n;
    memcpy(record, src, n);
    bytes += n;
    return n;
  }
  void flush() { flushed = true; }
  void close() { closed = true; }
  bool seek(size_t at) { return at == RECORD && fault != NoSeek; }
  size_t read(uint8_t* out, size_t n) {
    memcpy(out, record, n);
    if (fault == Corrupt) out[n - 1] ^= 0x55;
    return n - (fault == ShortRead);
  }
  struct Handle {
    MockFile* file;
    explicit operator bool() const { return bool(*file); }
    size_t size() { return file->size(); }
    size_t write(const uint8_t* src, size_t n) { return file->write(src, n); }
    void flush() { file->flush(); }
    void close() { file->close(); }
    bool seek(size_t at) { return file->seek(at); }
    size_t read(uint8_t* dst, size_t n) { return file->read(dst, n); }
  };
  Handle open(bool write) { writing = write; return {this}; }
};

void binary_checked_after_flush_and_close() {
  uint8_t rec[RECORD] = {18, 2, 1};
  for (int i = MockFile::None; i <= MockFile::WrongEnd; ++i) {
    MockFile f;
    f.fault = MockFile::Fault(i);
    const bool ok = marks::appendRecord([&](bool write) { return f.open(write); }, 1, rec);
    TEST_ASSERT_EQUAL(i == MockFile::None, ok);
  }
  MockFile f;
  f.bytes = RECORD + 1;
  TEST_ASSERT_FALSE(marks::appendRecord([&](bool write) { return f.open(write); }, 1, rec));
  TEST_ASSERT_EQUAL(RECORD + 1, f.bytes);
}

int main() {
  UNITY_BEGIN();
  RUN_TEST(only_current_accepted_gps_is_geotagged);
  RUN_TEST(complete_csv_with_quotes_and_absent_coordinates);
  RUN_TEST(broken_history_or_exhausted_ids_never_wrap);
  RUN_TEST(psram_tail_preserves_indices_after_reboot_and_wrap);
  RUN_TEST(binary_checked_after_flush_and_close);
  return UNITY_END();
}
