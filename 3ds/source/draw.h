#pragma once

#include <3ds.h>

#ifdef __cplusplus
extern "C" {
#endif

// Fills the frame buffer with a vertical gradient.
void draw_background(u8 *fb, int width, int height);

// Draws one line of text. Only A-Z, 0-9 and a few symbols are known; lower
// case is turned into upper case. scale 1 is 5x7 pixels, scale 3 is 15x21.
void draw_text(u8 *fb, int width, int height, int x, int y, const char *text, int scale, u32 rgb);

// Width in pixels that draw_text needs for this text.
int draw_text_width(const char *text, int scale);

#ifdef __cplusplus
}
#endif
