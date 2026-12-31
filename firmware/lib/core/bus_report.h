#pragma once
#include <stdio.h>
#include <stdint.h>

// The last successful write-only transfer is not proof of an ACK or of
// a visible frame. Absence of a confirmed mode isn't proof of a dead LCD.
namespace busreport {
inline const char* lcd(bool present, bool software, uint8_t address) {
  if (!present) return "?";
  if (software) return "без ACK";
  if (address == 0x3e) return "0x3E";
  if (address == 0x3f) return "0x3F";
  return "?";
}
struct Line {
  char text[96]{};
  void format(const char* panel, bool paused, bool simulated, bool bme, bool bmeId,
              bool ina, bool accel72, bool mpu, bool compass) {
    if (paused || simulated) {
      snprintf(text,sizeof(text),"I2C: LCD=%s SENS=%s",panel,paused?"пауза":"тест");
      return;
    }
    snprintf(text,sizeof(text),"I2C: LCD=%s BME280=%s INA219=%s MPU6050=%s QMC=%s",
             panel,bme?(bmeId?"да":"ID?"):"нет",ina?"да":"нет",
             accel72?"0x72":(mpu?"да":"нет"),compass?"да":"нет");
  }
};
}
