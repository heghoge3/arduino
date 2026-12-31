#pragma once
#include "start_guard.h"
namespace guardedboot {
#ifdef V2_START_GUARD
void inspect(bool cold);
void mark(startguard::Phase phase);
void enter(startguard::Phase phase);
#else
inline void inspect(bool) {}
inline void mark(startguard::Phase) {}
inline void enter(startguard::Phase) {}
#endif
}
