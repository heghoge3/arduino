#pragma once

#include <U8g2lib.h>
#include <string.h>

// The triangles are pixels, independent of Cyrillic font coverage.
namespace lcd {
inline void small(U8G2& d) { d.setFont(u8g2_font_5x8_t_cyrillic); }
inline void normal(U8G2& d) { d.setFont(u8g2_font_6x13_t_cyrillic); }
// The 5x8 and 6x13 fonts draw a period as a small plus. Keep its exact
// advance and draw a baseline dot, including in coordinates and versions.
inline void text(U8G2& d, int x, int y, const char* s) {
  if (!strchr(s,'.') || d.getMaxCharWidth()>=8) { d.drawUTF8(x,y,s); return; }
  auto* decoder=u8g2_GetU8x8(d.getU8g2());
  u8x8_utf8_init(decoder);
  while (*s) {
    const auto c=u8x8_utf8_next(decoder,uint8_t(*s++));
    if (c>=0xfffe) continue;
    if (c!='.') x+=d.drawGlyph(x,y,c);
    else {
      const int width=u8g2_GetGlyphWidth(d.getU8g2(),'.');
      d.drawBox(x+(width-2)/2,y-2,2,2);
      x+=width;
    }
  }
}
// Local numeric values only. Keep the point in GPS notation and versions.
inline const char* decimalComma(char* value) {
  for (auto* p=value; *p; ++p) {
    if (*p=='.' && p!=value && p[-1]>='0' && p[-1]<='9' && p[1]>='0' && p[1]<='9')
      *p=',';
  }
  return value;
}
inline void center(U8G2& d, int y, const char* s) {
  text(d,(128-d.getUTF8Width(s))/2, y, s);
}
inline void right(U8G2& d, int y, const char* s) {
  text(d,128-d.getUTF8Width(s), y, s);
}
inline void triangle(U8G2& d, int x, int y, bool up) {
  for (int i=0; i<5; ++i) d.drawHLine(x+4-i, y+(up ? i : 4-i), 1+2*i);
}
inline void key(U8G2& d, int x, bool up, const char* caption) {
  d.drawRBox(x, 52, 13, 12, 2);
  d.setDrawColor(0);
  triangle(d,x+2,55,up);
  d.setDrawColor(1);
  text(d,x+16, 61, caption);
}
inline void footer(U8G2& d, const char* up, const char* down) {
  d.drawHLine(0,50,128);
  normal(d);
  if (d.getUTF8Width(up) + d.getUTF8Width(down) > 90) small(d);
  if (*up) key(d,0,true,up);
  if (*down) {
    const int afterCaption=22+d.getUTF8Width(up);
    const int preferred=afterCaption>65 ? afterCaption : 65;
    const int limit=112-d.getUTF8Width(down);
    key(d, preferred<limit ? preferred : limit, false, down);
  }
}
} // namespace lcd
