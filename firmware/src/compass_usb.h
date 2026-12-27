#pragma once
#include <stdint.h>
#include "compass_page.h"

namespace compassusb {
void begin();

// One physical sensor, shared by the LCD and USB. Never replace a USB session.
void openPage(bool paused);
void closePage();
bool pageCalibrating();
compasspage::View pageView(bool paused);
enum class Result { Ignored, Done, Failed };
Result pageAction(compasspage::Action action, bool paused);
bool command(const char* line, bool paused);
void poll(float offsetDeg, bool inverted);
void stop();
bool active();
bool calibrating();
float heading();
float navigationHeading(); // filtered magnetic angle, local display session only
uint8_t checkCode();
void diagnostics();
}
