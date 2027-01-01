"""Build the 128x64 first-pairing strip from firmware 0.1.53 with a host C++ compiler.

Run from the repository root with python3 android/tools/export_pairing_lcd.py
/path/to/U8g2-2.36.5/src (Arduino U8g2 library, Pillow, git and GCC required).
Only the rendered monochrome screens ship in the app. No sensors or I/O.
"""
import subprocess
import sys
from pathlib import Path
from tempfile import TemporaryDirectory

from PIL import Image

FW = "c90c7d841101f4427e781f2426bb514071845433"
OUTPUT = Path("android/app/src/main/res/drawable-nodpi/polimer_lcd.png")
# Provide the few globals read by the firmware layout functions. Leave missing
# measurements and time unknown so the guide cannot present simulated readings.
PRELUDE = """
#include <cmath>
#include <cstdio>
#include <initializer_list>
#include "hike_menu.h"
#include "lcd_widgets.h"
using namespace lcd;
using namespace std;
using hike::Page;
constexpr int BTN_LONG_MS = 1500;
hike::State H;
struct {
  bool recording;
  struct { unsigned active() { return 0; } } alerts;
  struct { bool critical() { return false; } } power;
} P;
struct {
  struct { bool batteryKnown() { return false; } unsigned pct; } pwr;
  struct { bool ok; double tempCorr; } env;
  bool spoof, gpsOn, recovering;
  unsigned satsUsed, now;
} N;
struct { int tempUnit, tzMin; } S;
namespace clockx { bool trusted() { return false; } }
namespace options { double temperature(double c,int) { return c; } }
namespace radio {
  bool pairing = false;
  bool pairingOpen() { return pairing; }
  bool windowOpen() { return false; }
  bool connected() { return false; }
  bool secured() { return false; }
  bool live() { return false; }
}
bool measurementsPaused() { return false; }
bool freshGps() { return false; }
"""
MAIN = """
int main() {
  U8G2 d;
  u8g2_Setup_st7567_jlx12864_f(d.getU8g2(), U8G2_R0, u8x8_byte_empty, u8x8_dummy_cb);
  d.clearBuffer();
  auto snapshot = [&] {
    fwrite(d.getBufferPtr(), 1, 1024, stdout);
    d.clearBuffer();
  };
  home(d);
  snapshot();
  hike::Menu menu;
  menu.menu(hike::IDLE);
  for (menu.selected=0; menu.selected<menu.count(hike::IDLE); ++menu.selected) {
    list(d,menu);
    snapshot();
    if (menu.item(menu.selected,hike::IDLE)==Page::Phone) break;
  }
  phone(d); footer(d,"Меню","Добавить"); snapshot();
  confirm(d,Page::Pair,0); snapshot();
  radio::pairing=true;
  phone(d); footer(d,"Меню","Домой"); snapshot();
}
"""


def export(u8g2, work):
    for name in ("src/device_lcd.h", "src/lcd_widgets.h", "lib/core/hike_menu.h",
                 "lib/core/hike_state.h", "lib/core/screen_input.h", "lib/core/proto.h"):
        (work / Path(name).name).write_bytes(
            subprocess.check_output(["git", "show", f"{FW}:firmware/{name}"]))
    panel = (work / "device_lcd.h").read_text()
    # Compile the real widgets, excluding hardware headers and unrelated pages.
    functions = "".join(panel[panel.index(start):panel.index(stop)] for start, stop in (
        ("inline const char* label", "inline bool freshGps"),
        ("inline void home(", "inline void line("),
        ("inline void phone(", "inline void checks("),
    ))
    (work / "lcd.cpp").write_text(PRELUDE + functions + MAIN)
    sources = sorted((u8g2 / "clib").glob("u8*.c"))
    flags = ["-ffunction-sections", "-fdata-sections"]
    subprocess.run(["gcc", *flags, "-c", *sources], cwd=work, check=True)
    subprocess.run(["g++", "-std=c++17", *flags, "-I", u8g2, "lcd.cpp", *work.glob("*.o"),
                    "-Wl,--gc-sections", "-o", "lcd"], cwd=work, check=True)
    data = subprocess.check_output([work / "lcd"])
    if len(data) != 11 * 1024:
        raise ValueError("Menu changed. Check the guide frame indices.")
    # ST7567 pages hold eight vertical dots in each byte.
    mask = Image.new("1", (128, 64 * 11))
    mask.putdata([255 if data[y // 8 * 128 + x] & 1 << (y % 8) else 0
                  for y in range(mask.height) for x in range(mask.width)])
    mask.save(OUTPUT, transparency=0)


if __name__ == "__main__":
    with TemporaryDirectory() as directory:
        export(Path(sys.argv[1]).resolve(), Path(directory))
