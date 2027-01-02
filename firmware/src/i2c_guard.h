#pragma once
#include "i2c_health.h"

namespace i2cguard {
void begin();
bool blocked();
void noReply();
// Call only between complete Wire transactions on the main loop.
bool due();
i2chealth::Failure reason();
uint32_t retryMs();
bool recover();
}
