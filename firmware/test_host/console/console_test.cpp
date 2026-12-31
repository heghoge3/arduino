#include <cassert>
#include <cstddef>
#include <cstdio>
#include <deque>
#include <string>
#include <vector>

static std::vector<std::string> received;
static struct {
  std::deque<unsigned char> data;
  bool unavailable = false, lost = false, refill = false;
  int reads = 0;
  int available() const { return unavailable ? -1 : int(data.size()); }
  int read() {
    // Stop a broken loop on the host too.
    ++reads;
    assert(reads <= 256 && "serial polling never returned to loop");
    if (lost || unavailable || data.empty()) return -1;
    const int value = data.front();
    data.pop_front();
    if (refill) data.push_back('\n');
    return value;
  }
  void feed(const std::string &s) { data.insert(data.end(),s.begin(),s.end()); }
} Serial;

#include "console.inc"

int main() {
  Serial.unavailable = true;
  console();
  assert(Serial.reads == 0 && received.empty());
  Serial.unavailable = false;
  Serial.feed("di");
  console();
  Serial.lost = true;
  Serial.feed("ag\r\ninfo\n");
  console();
  assert(Serial.reads == 3 && received.empty());
  Serial.lost = false;
  console();
  assert((received == std::vector<std::string>{"diag","info"}));
  const std::string pair = "st\r\n\nhelp\n";
  for (size_t split = 0; split <= pair.size(); ++split) {
    received.clear();
    Serial.reads = 0;
    Serial.feed(pair.substr(0, split));
    console();
    Serial.feed(pair.substr(split));
    console();
    assert((received == std::vector<std::string>{"st","help"}));
  }
  for (int count = 0; count <= 256; ++count) {
    received.clear();
    Serial.reads = 0;
    Serial.refill = true;
    Serial.feed(std::string(count, '\n'));
    console();
    assert(Serial.reads == count && Serial.available() == count && received.empty());
    Serial.refill = false;
    Serial.reads = 0;
    console();
    assert(Serial.reads == count && Serial.available() == 0);
  }
  puts("PASS: missing RX queue, failed read, split commands and 257 continuous input depths");
}
