#include "pad.h"

#include <3ds.h>
#include <stdlib.h>
#include <string.h>

#include "ui.h"

static bool s_cstick = false;
static uint16_t s_seq = 0;

static int16_t axis_scale(int v, int in_max)
{
    if (v > in_max)
        v = in_max;
    if (v < -in_max)
        v = -in_max;
    return (int16_t)((v * 32767) / in_max);
}

bool pad_init(void)
{
    // irrst owns the C-stick on a New 3DS and the Circle Pad Pro on an Old 3DS.
    s_cstick = R_SUCCEEDED(irrstInit());
    return s_cstick;
}

bool pad_has_cstick(void)
{
    return s_cstick;
}

static int16_t axis_from_touch(int v, int centre, int half)
{
    if (half <= 0)
        return 0;
    int d = (v - centre) * 32767 / half;
    if (d > 32767)
        d = 32767;
    if (d < -32767)
        d = -32767;
    return (int16_t)d;
}

void pad_read(PadPacket *p, int mode)
{
    memset(p, 0, sizeof(*p));

    u32 held = hidKeysHeld();
    if (held & KEY_A)
        p->buttons |= DB_BTN_CROSS;
    if (held & KEY_B)
        p->buttons |= DB_BTN_CIRCLE;
    if (held & KEY_X)
        p->buttons |= DB_BTN_SQUARE;
    if (held & KEY_Y)
        p->buttons |= DB_BTN_TRIANGLE;
    if (held & KEY_L)
        p->buttons |= DB_BTN_L1;
    if (held & KEY_R)
        p->buttons |= DB_BTN_R1;
    if (held & KEY_ZL)
        p->buttons |= DB_BTN_L2;
    if (held & KEY_ZR)
        p->buttons |= DB_BTN_R2;
    if (held & KEY_SELECT)
        p->buttons |= DB_BTN_SHARE;
    if (held & KEY_START)
        p->buttons |= DB_BTN_OPTIONS;
    if (held & KEY_DUP)
        p->buttons |= DB_BTN_UP;
    if (held & KEY_DDOWN)
        p->buttons |= DB_BTN_DOWN;
    if (held & KEY_DLEFT)
        p->buttons |= DB_BTN_LEFT;
    if (held & KEY_DRIGHT)
        p->buttons |= DB_BTN_RIGHT;

    circlePosition circle;
    hidCircleRead(&circle);
    p->lx = axis_scale(circle.dx, 156);
    p->ly = -axis_scale(circle.dy, 156); // +Y is up on Android sticks

    if (s_cstick) {
        circlePosition cstick;
        irrstScanInput();
        irrstCstickRead(&cstick);
        p->rx = axis_scale(cstick.dx, 156);
        p->ry = -axis_scale(cstick.dy, 156);
    }

    touchPosition touch;
    hidTouchRead(&touch);
    bool touching = (held & KEY_TOUCH) != 0;

    p->flags = touching ? 1 : 0;
    if (touching) {
        p->tx = (int16_t)touch.px;
        p->ty = (int16_t)touch.py;
    }

    if (mode == MODE_TOUCH && touching) {
        int insideX = touch.px >= UI_PAD_X0 && touch.px <= UI_PAD_X1;
        int insideY = touch.py >= UI_PAD_Y0 && touch.py <= UI_PAD_Y1;
        if (insideX && insideY) {
            int cx = (UI_PAD_X0 + UI_PAD_X1) / 2;
            int cy = (UI_PAD_Y0 + UI_PAD_Y1) / 2;
            int hw = (UI_PAD_X1 - UI_PAD_X0) / 2;
            int hh = (UI_PAD_Y1 - UI_PAD_Y0) / 2;
            p->rx = axis_from_touch(touch.px, cx, hw);
            p->ry = -axis_from_touch(touch.py, cy, hh);
        }
    }

    p->mode = (uint8_t)mode;
    p->seq = s_seq++;
}
