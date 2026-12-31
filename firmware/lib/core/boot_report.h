#pragma once
#include <stdint.h>
#include <stdio.h>

// The log wire format and SD store permit 80 UTF-8 bytes per message.
namespace bootreport {
inline const char* reason(uint8_t code) {
  switch (code) {
    case 1: return "питание";
    case 2: return "внешний сброс";
    case 3: return "сброс ПО";
    case 4: return "сбой ПО (panic)";
    case 5: case 6: case 7: return "зависание WDT";
    case 8: return "после сна";
    case 9: return "просадка";
    case 10: return "SDIO";
    default: return "другое";
  }
}
struct Lines {
  char boot[96]{};
  char totals[96]{};
  void format(uint32_t count,uint8_t code,uint8_t major,uint8_t minor,uint8_t patch) {
    snprintf(boot,sizeof(boot),"включение #%lu: %s [%u] %u.%u.%u",
             (unsigned long)count,reason(code),unsigned(code),unsigned(major),unsigned(minor),unsigned(patch));
  }
  void summary(uint32_t power,uint32_t panic,uint64_t watchdog,uint32_t brown) {
    snprintf(totals,sizeof(totals),"пит %lu сбой %lu WDT %llu спад U %lu",
             (unsigned long)power,(unsigned long)panic,(unsigned long long)watchdog,(unsigned long)brown);
  }
};
}
