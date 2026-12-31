# ПОЛИМЕР Тест 106 · прошивка 0.1.65

Для работы с этой версией используйте два каталога из соответствующих веток.

| Каталог | Ветка с параметрами выпуска | Исходный коммит до подготовки сборки |
| --- | --- | --- |
| android/ | [sources/polimer-106-android](https://github.com/heghoge3/arduino/tree/sources/polimer-106-android/android) | `daf80d4ee6d034062b3c2f36ac92e37c98b21e98` |
| firmware/ | [sources/polimer-0.1.65-firmware](https://github.com/heghoge3/arduino/tree/sources/polimer-0.1.65-firmware/firmware) | `9a6177dc92ff4e8f0d0c7e0110b61de8e3c94f3c` |

В каждой ветке актуален указанный для неё каталог. Для Android уже применён профиль night, versionCode 106, версия 0.10.75-night.11, пакет com.vabugeode.app.night. В assets/firmware лежит подписанный комплект OTA из [опубликованной сборки 106](https://github.com/heghoge3/arduino/commit/488cde63c049433770ea1c8e2bedfb720db604e6). Для прибора выбран профиль PlatformIO s3, V2_FW_PATCH равен 65.

SHA-256 опубликованного app.bin равен `7abb5a64a31a3aaf51fb1a4dee5597be91cf55e0ba37f7d9cf5e4d00542c002d`. Локальная пересборка может дать другой хеш. Для обновления установленного Android-приложения требуется прежняя подпись. Закрытые ключи в публикацию не входят.
