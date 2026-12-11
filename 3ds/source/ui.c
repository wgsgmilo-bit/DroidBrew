#include "ui.h"

#include <3ds.h>
#include <stdarg.h>
#include <stdio.h>
#include <string.h>

#define ROWS 30
#define COLS 40

static char s_grid[ROWS][COLS + 1];
static PrintConsole *s_con = NULL;

static void clear_grid(void)
{
    memset(s_grid, ' ', sizeof(s_grid));
    for (int r = 0; r < ROWS; r++)
        s_grid[r][COLS] = '\0';
}

static void put(int row, int col, const char *text)
{
    if (row < 0 || row >= ROWS)
        return;
    for (int i = 0; text[i] && col < COLS; i++, col++)
        if (col >= 0)
            s_grid[row][col] = text[i];
}

static void putf(int row, int col, const char *fmt, ...)
{
    char tmp[64];
    va_list args;
    va_start(args, fmt);
    vsnprintf(tmp, sizeof(tmp), fmt, args);
    va_end(args);
    put(row, col, tmp);
}

static void box(int row0, int row1)
{
    put(row0, 0, "+");
    for (int c = 1; c < COLS - 1; c++)
        s_grid[row0][c] = '-';
    put(row0, COLS - 1, "+");

    for (int r = row0 + 1; r < row1; r++) {
        put(r, 0, "|");
        put(r, COLS - 1, "|");
    }

    put(row1, 0, "+");
    for (int c = 1; c < COLS - 1; c++)
        s_grid[row1][c] = '-';
    put(row1, COLS - 1, "+");
}

void ui_init(void)
{
    s_con = consoleGetDefault();
}

bool ui_hit_mode_button(int x, int y)
{
    return x >= UI_MODE_BTN_X0 && x <= UI_MODE_BTN_X1 && y >= UI_MODE_BTN_Y0 && y <= UI_MODE_BTN_Y1;
}

void ui_draw(const UiState *st)
{
    clear_grid();

    put(0, 1, "DroidBrew  -  Android on your 3DS");
    putf(2, 1, "Phone IP: %s", st->host);
    put(3, 1, "Press SELECT to change this.");

    if (st->connected)
        putf(4, 1, "Link:  OK   %dx%d  %d fps", st->width, st->height, st->fps);
    else
        put(4, 1, "Link:  waiting for the phone...");

    if (st->pad_ready)
        put(5, 1, "Pad:   sending to phone");
    else
        put(5, 1, "Pad:   no pad link yet");

    put(6, 1, "[X] mode   [SELECT] IP   [START] quit");
    put(7, 1, st->cstick ? "C-stick: found" : "C-stick: not on this 3DS");

    // Mode button (rows 8..10, the pixel box is UI_MODE_BTN_*).
    put(8, 1, "+--------------------------------------+");
    put(9, 1, "|");
    put(9, 5, st->mode == MODE_TOUCH ? "MODE: TOUCH CONTROLS  (tap)" : "MODE: CONTROLLER      (tap)");
    put(9, COLS - 1, "|");
    put(10, 1, "+--------------------------------------+");

    // Touch camera pad (rows 12..29, the pixel box is UI_PAD_*).
    box(12, 29);
    if (st->mode == MODE_TOUCH) {
        put(13, 4, "TOUCH CAMERA PAD");
        put(15, 4, "Move your thumb here to");
        put(16, 4, "turn the camera.");
        put(18, 4, "Tap MODE above to go");
        put(19, 4, "back to the controller.");
        // Cross hair in the middle of the pad.
        put(21, 19, "|");
        put(21, 20, "+");
        put(21, 18, "-");
    } else {
        put(13, 4, "CAMERA: CONTROLLER");
        if (st->cstick) {
            put(15, 4, "Use the C-stick to move");
            put(16, 4, "the camera.");
        } else {
            put(15, 4, "This 3DS has no C-stick.");
            put(16, 4, "Tap MODE to use touch.");
        }
        put(18, 4, "This pad is off.");
    }

    for (int r = 0; r < ROWS; r++) {
        if (s_con) {
            s_con->cursorX = 0;
            s_con->cursorY = r;
        }
        printf("%s", s_grid[r]);
    }
    fflush(stdout);
}
