#pragma once
#include "Arduino.h"
#include "SD.h"
#include "dlog.h"
#include "sleep_power.h"
#include <cassert>
namespace storage { bool sdOk() { return true; } }
namespace clockx {
bool trusted() { return false; }
uint32_t now() { return 1790000000; }
}
