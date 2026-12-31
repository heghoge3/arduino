// Кнопки, пищалка, светодиод, экран (ТЗ, раздел 10). Раскладка кнопок — в config.h.
#pragma once
#include <stdint.h>
#include "screen_input.h"
#ifdef V2_START_GUARD
#include "start_guard.h"
#endif
#include "hike_marks.h"
#include "polimer_sounds.h"

namespace ui {

using Button = screeninput::Button;

using Sound = polimer_sounds::Id;

// wakePin — кнопка, разбудившая из сна: при наличии экрана только включает его.
void begin(bool coldBoot, int wakePin = -1, bool motionResult = false, const char* bootTitle = nullptr);
// Опрос кнопок (с антидребезгом). Вызывать каждую итерацию
Button poll(bool actionsBlocked = false);
void recordingChanged();
Button menuButton(Button event);
void hikeResult(bool ok);
void markResult(marks::Result result);
bool anyHeld();
bool buttonPressed();
uint8_t buttonMask();

#ifdef V2_START_GUARD
bool guardNotice(startguard::Phase phase, const startguard::Info* info=nullptr);
void guardOff();
#endif
void beginSound();
bool soundReady();  // Обработчик запущен, независимо от режима звука
bool play(Sound s);  // Начат сигнал или поиск принят в очередь после тревоги
void stopSound();
bool busy();  // играет звук или горит светодиод

void screenOn();
void showMotionTest();
bool motionTestVisible();
bool screenActive();
bool navigationVisible();
void targetChanged();
const char* lastLcdResult();
uint8_t lcdAttempts();
uint32_t lcdFrames();
uint16_t lcdSoftAcks();
// Периодические кадры компаса ограничены по частоте на общей шине I²C.
void draw(bool periodic = false);
void refreshCompass();
void splash(const char* line2);
void sleep();

}  // namespace ui
