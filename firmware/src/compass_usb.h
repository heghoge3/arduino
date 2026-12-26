#pragma once
#include <stdint.h>

namespace compassusb {
void begin();
bool command(const char* line, bool paused);
void poll(float offsetDeg, bool inverted);
void stop();
bool active();
bool calibrating();
float heading();
uint8_t checkCode();
void diagnostics();
}
