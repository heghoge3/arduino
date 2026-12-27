#pragma once
#include "lcd_widgets.h"
#include "motion_probe.h"

namespace motionlcd {
using namespace motionprobe;
using namespace lcd;

inline const char* reason(Result r) {
  switch (r) {
    case Result::Hike: return "Завершите поход";
    case Result::Phone: return "Отключите Bluetooth";
    case Result::Power: return "Без USB, заряд > 20%";
    case Result::Busy: return "Прибор занят";
    case Result::Sensor: return "Нет датчика 0x72";
    case Result::Map: return "Другие настройки";
    case Result::Io: return "Регистры не совпали";
    case Result::Restore: return "Выключите питание";
    case Result::Cancel: return "Тест отменён";
    case Result::Unstable: return "Нет покоя";
    case Result::IdleHigh: return "GPIO4 уже высокий";
    case Result::FalseAlarm: return "Сигнал в покое";
    case Result::NoTilt: return "Наклон не замечен";
    case Result::NoMotion: return "Нет флага движения";
    case Result::NoPin: return "Нет сигнала GPIO4";
    case Result::Setup: return "Сон отменён";
    case Result::Timer: return "Разбудил таймер";
    case Result::Early: return "Слишком рано";
    case Result::Unconfirmed: return "Пробуждение спорно";
    case Result::Pass: return "Движение разбудило";
    default: return "";
  }
}
inline void draw(U8G2& d,const Trial& t) {
  small(d);
  d.drawUTF8(0,8,"ТЕСТ ДВИЖЕНИЯ");
  right(d,8,t.stage==Stage::Done ? "ИТОГ" : "0x72");
  d.drawHLine(0,11,128);
  const char* title="Положите на стол";
  const char* hint="";
  switch (t.stage) {
    case Stage::Idle: title="Проверить INT?"; hint="Отключите Bluetooth"; break;
    case Stage::Place: hint="Отпустите кнопки"; break;
    case Stage::Warm: case Stage::Quiet: title="Не двигайте"; hint="Проверяем покой"; break;
    case Stage::Tilt: title="Наклоните на бок"; hint="Держите до подсказки"; break;
    case Stage::Replace: title="Верните на стол"; hint="Датчик и GPIO4 в норме"; break;
    case Stage::Countdown: case Stage::Sleep:
      title="Когда экран погаснет"; hint="Ждите 2 с, наклоните"; break;
    case Stage::Done:
      title=reason(t.result);
      if (t.result==Result::Restore) hint="Сбой возврата настроек";
      else if (t.result==Result::NoMotion || t.motion) {
        hint=t.motion ? (t.signal ? "Датчик да   GPIO4 да" : "Датчик да   GPIO4 нет")
                      : (t.signal ? "Датчик ?    GPIO4 да" : "Датчик ?    GPIO4 нет");
      } else if (t.result==Result::IdleHigh || t.result==Result::FalseAlarm) hint="Повторите в покое";
      else if (t.result==Result::Busy) hint="Повторите позже";
      else if (t.result==Result::Io || t.result==Result::Map) hint="Режим не подтверждён";
      else hint="Сон не проверен";
      break;
  }
  normal(d);
  center(d,27,title);
  small(d);
  center(d,42,hint);
  if (t.active()) footer(d,"Отмена","");
  else footer(d,"Меню",t.result==Result::Restore ? "" : "Держи 1,5 с");
}
} // namespace motionlcd
