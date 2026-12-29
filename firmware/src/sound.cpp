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

// Serialize hardware writes with stopSound, including immediately before sleep.
void output() {
  static uint16_t lastHz=0;
  static uint32_t lastRgb=0;
  const uint16_t hz=player.hz();
  if (lastHz!=hz) {
#if BUZZER_ACTIVE
    digitalWrite(PIN_BUZZER,hz ? HIGH : LOW);
#else
    ledcWriteTone(0,hz);
#endif
    lastHz=hz;
  }
  const uint32_t rgb=player.rgb();
  if (lastRgb!=rgb) {
    neopixelWrite(PIN_RGB,uint8_t(rgb>>16),uint8_t(rgb>>8),uint8_t(rgb));
    lastRgb=rgb;
  }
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
  ledcSetup(0,BUZZER_TONE_HZ,8);
  ledcAttachPin(PIN_BUZZER,0);
  ledcWriteTone(0,0);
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

void play(Sound id) {
  if (!worker || id==Sound::None) return;
  xSemaphoreTake(lock,portMAX_DELAY);
  player.request(id,S.sound,millis());
  output();
  xSemaphoreGive(lock);
  xTaskNotifyGive(worker);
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
