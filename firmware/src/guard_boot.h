#pragma once
#include "start_guard.h"
namespace guardedboot {
#ifdef V2_START_GUARD
void inspect(bool cold);
startguard::Phase mark(startguard::Phase phase);
void enter(startguard::Phase phase);
#else
inline void inspect(bool) {}
inline startguard::Phase mark(startguard::Phase) { return startguard::Phase::Clear; }
inline void enter(startguard::Phase) {}
#endif
}
