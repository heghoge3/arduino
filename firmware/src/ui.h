// Кнопки, пищалка, светодиод, экран (ТЗ, раздел 10). Раскладка кнопок — в config.h.
#pragma once
#include <stdint.h>
#include "screen_input.h"

namespace ui {

using Button = screeninput::Button;

enum class Sound : uint8_t {
  MARK,         // короткий писк
  CLAP,         // громкий длинный + вспышка — «хлопушка» для синхронизации камер
  FIX,          // поймал спутники
  ALERT_SPOOF,  // три коротких
  ALERT_BATT,   // два длинных
  FIND,         // «найди меня» — 5 с
  WINDOW,       // окно подключения открыто
  ACHIEVEMENT,  // короткая наградная последовательность
};

// wakePin — кнопка, разбудившая из сна: при наличии экрана только включает его.
void begin(bool coldBoot, int wakePin = -1);
// Опрос кнопок (с антидребезгом). Вызывать каждую итерацию
Button poll(bool actionsBlocked = false);
Button menuButton(Button event);
void hikeResult(bool ok);
bool anyHeld();
bool buttonPressed();
uint8_t buttonMask();

void play(Sound s);
bool busy();  // играет звук или горит светодиод

void screenOn();
bool screenActive();
bool navigationVisible();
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
