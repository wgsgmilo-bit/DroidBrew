#pragma once

#include <stdbool.h>

enum {
    MODE_CONTROLLER = 0, // C-stick or Circle Pad Pro moves the camera
    MODE_TOUCH = 1       // the bottom screen moves the camera
};

// Bottom screen blocks, in pixels (bottom screen is 320x240).
#define UI_MODE_BTN_X0 8
#define UI_MODE_BTN_Y0 56
#define UI_MODE_BTN_X1 311
#define UI_MODE_BTN_Y1 88

#define UI_PAD_X0 4
#define UI_PAD_Y0 96
#define UI_PAD_X1 315
#define UI_PAD_Y1 235

typedef struct {
    int mode;
    bool connected;
    bool pad_ready;   // input socket is open
    bool cstick;      // a C-stick or Circle Pad Pro was found
    int fps;          // decoded frames per second
    int width;        // video size from the Android device
    int height;
    char host[64];
    int port;
} UiState;

void ui_init(void);
void ui_draw(const UiState *st);

// True when (x,y) is inside the mode button.
bool ui_hit_mode_button(int x, int y);
