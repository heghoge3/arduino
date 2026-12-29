#include "ui.h"
#include <Arduino.h>
#include <freertos/FreeRTOS.h>
#include <freertos/semphr.h>
#include <freertos/task.h>
#include "app.h"
#include "pins.h"
#include "sound_player.h"

namespace ui {
namespace {
polimer_sounds::Player player;
SemaphoreHandle_t lock=nullptr;
TaskHandle_t worker=nullptr;

#if !BUZZER_ACTIVE
bool pwmReady=false;
bool prepareToneTimer() {
  if (pwmReady) return true;
  if (!ledcSetup(0,BUZZER_TONE_HZ,8)) return false;
  ledcAttachPin(PIN_BUZZER,0);
  ledcWriteTone(0,0);
  pwmReady=true;
  return true;
}
#endif

// Serialize hardware writes with stopSound, including immediately before sleep.
bool output() {
  bool applied=true;
  static uint16_t lastHz=0;
  static uint32_t lastRgb=0;
  const uint16_t hz=player.hz();
  if (lastHz!=hz) {
#if BUZZER_ACTIVE
    digitalWrite(PIN_BUZZER,hz ? HIGH : LOW);
#else
    // A failed timer change leaves the old duty in place. Explicitly
    // silence it, and do not cache the requested frequency as successful.
    if (hz) applied=prepareToneTimer() && ledcWriteTone(0,hz)!=0;
    if (pwmReady && (!hz || !applied)) ledcWriteTone(0,0);
#endif
    lastHz=applied ? hz : 0;
  }
  const uint32_t rgb=player.rgb();
  if (lastRgb!=rgb) {
    neopixelWrite(PIN_RGB,uint8_t(rgb>>16),uint8_t(rgb>>8),uint8_t(rgb));
    lastRgb=rgb;
  }
  return applied;
}

void run(void*) {
  for (;;) {
    xSemaphoreTake(lock,portMAX_DELAY);
    player.update(millis());
    output();
    // Idle indefinitely between sounds. The shortest LCD menu gap is 13 ms.
    const TickType_t wait=player.busy() ? pdMS_TO_TICKS(player.remaining(millis())) : portMAX_DELAY;
    xSemaphoreGive(lock);
    ulTaskNotifyTake(pdTRUE,wait);
  }
}
} // namespace

void beginSound() {
#if BUZZER_ACTIVE
  pinMode(PIN_BUZZER,OUTPUT);
  digitalWrite(PIN_BUZZER,LOW);
#else
  if (!prepareToneTimer()) {
    // Preserve the light signals. Retry on demand without an idle poll.
    pinMode(PIN_BUZZER,OUTPUT);
    digitalWrite(PIN_BUZZER,LOW);
  }
#endif
  neopixelWrite(PIN_RGB,0,0,0);
  lock=xSemaphoreCreateMutex();
  if (!lock || xTaskCreate(run,"sound",4096,nullptr,3,&worker)!=pdPASS) {
    worker=nullptr;
    if (lock) { vSemaphoreDelete(lock); lock=nullptr; }
    Serial.println("SOUND unavailable");
  }
}

bool soundReady() { return worker!=nullptr; }

bool play(Sound id) {
  if (!worker || id==Sound::None) return false;
  xSemaphoreTake(lock,portMAX_DELAY);
#if !BUZZER_ACTIVE
  if (id==Sound::Find && !prepareToneTimer()) {
    xSemaphoreGive(lock);
    return false;
  }
#endif
  player.request(id,S.sound,millis());
  const bool applied=output();
  const bool deferred=id==Sound::Find && polimer_sounds::alarm(player.active());
  const bool started=player.active()==id && applied;
  if (!applied && player.active()==id && (id==Sound::Find || id==Sound::Award)) {
    // A rejected phone command must not start later on a worker retry.
    player.stop();
    output();
  }
  xSemaphoreGive(lock);
  xTaskNotifyGive(worker);
  return started || deferred;
}

void stopSound() {
  if (!worker) return;
  xSemaphoreTake(lock,portMAX_DELAY);
  player.stop();
  output();
  xSemaphoreGive(lock);
  xTaskNotifyGive(worker);
}

bool busy() {
  if (!worker) return false;
  xSemaphoreTake(lock,portMAX_DELAY);
  const bool active=player.busy();
  xSemaphoreGive(lock);
  return active;
}
} // namespace ui
