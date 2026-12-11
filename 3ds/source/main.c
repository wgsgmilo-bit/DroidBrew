#include <3ds.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>

#include "net.h"
#include "pad.h"
#include "protocol.h"
#include "ui.h"
#include "video.h"

#define CFG_DIR "sdmc:/3ds/DroidBrew"
#define CFG_PATH CFG_DIR "/config.txt"

static char s_host[64] = "192.168.1.100";

static void load_config(void)
{
    FILE *f = fopen(CFG_PATH, "r");
    if (!f)
        return;

    char line[128];
    while (fgets(line, sizeof(line), f)) {
        if (strncmp(line, "ip=", 3) == 0) {
            char *v = line + 3;
            v[strcspn(v, "\r\n")] = '\0';
            if (v[0])
                snprintf(s_host, sizeof(s_host), "%s", v);
        }
    }
    fclose(f);
}

static void save_config(void)
{
    mkdir(CFG_DIR, 0777);
    FILE *f = fopen(CFG_PATH, "w");
    if (!f)
        return;
    fprintf(f, "ip=%s\n", s_host);
    fclose(f);
}

static void ask_for_ip(void)
{
    char buf[64];
    snprintf(buf, sizeof(buf), "%s", s_host);

    SwkbdState swkbd;
    swkbdInit(&swkbd, SWKBD_TYPE_NORMAL, 2, -1);
    swkbdSetHintText(&swkbd, "Android device IP");
    swkbdSetInitialText(&swkbd, buf);

    if (swkbdInputText(&swkbd, buf, sizeof(buf)) == SWKBD_BUTTON_RIGHT && buf[0]) {
        snprintf(s_host, sizeof(s_host), "%s", buf);
        save_config();
        video_restart(s_host);
    }
}

static void boot_message(const char *msg)
{
    consoleClear();
    printf("DroidBrew\n\n%s\n", msg);
    fflush(stdout);
    gfxFlushBuffers();
    gfxSwapBuffers();
}

int main(int argc, char **argv)
{
    (void)argc;
    (void)argv;

    gfxInitDefault();
    gfxSetDoubleBuffering(GFX_TOP, false);
    gfxSetDoubleBuffering(GFX_BOTTOM, false);
    consoleInit(GFX_BOTTOM, NULL);
    ui_init();

    // Put a real picture on the top screen before anything can fail.
    video_show_idle();

    // Show a frame first: Wi-Fi init can take seconds, and the user must
    // never look at a black screen with no way back to the HOME menu.
    boot_message("Starting...");
    video_show_idle();

    load_config();
    pad_init();

    // No C-stick means the touch pad is the only camera control.
    int mode = pad_has_cstick() ? MODE_CONTROLLER : MODE_TOUCH;

    video_start(s_host, DB_VIDEO_PORT);

    int padFd = -1;
    u64 lastPadTry = 0;
    u64 lastDraw = 0;
    int drawnMode = -1;
    int drawnLink = -1;

    while (aptMainLoop()) {
        hidScanInput();
        u32 down = hidKeysDown();

        if (down & KEY_START)
            break;

        touchPosition touch;
        hidTouchRead(&touch);
        if ((down & KEY_TOUCH) && ui_hit_mode_button(touch.px, touch.py))
            mode = (mode == MODE_TOUCH) ? MODE_CONTROLLER : MODE_TOUCH;

        if (down & KEY_X)
            mode = (mode == MODE_TOUCH) ? MODE_CONTROLLER : MODE_TOUCH;

        if (down & KEY_SELECT)
            ask_for_ip();

        PadPacket packet;
        pad_read(&packet, mode);

        if (net_is_ready() && padFd < 0 && osGetTime() - lastPadTry > 2000) {
            lastPadTry = osGetTime();
            padFd = net_connect(s_host, DB_INPUT_PORT);
        }
        if (padFd >= 0) {
            if (net_send_all(padFd, &packet, sizeof(packet)) < 0) {
                net_close(padFd);
                padFd = -1;
                lastPadTry = osGetTime();
            }
        }

        video_blit_top();

        long long now = (long long)osGetTime();
        int linkNow = video_connected() ? 1 : 0;
        if (mode != drawnMode || linkNow != drawnLink || now - (long long)lastDraw > 500) {
            UiState st;
            memset(&st, 0, sizeof(st));
            st.mode = mode;
            st.connected = video_connected();
            st.pad_ready = padFd >= 0;
            st.cstick = pad_has_cstick();
            st.fps = video_fps();
            st.width = video_width();
            st.height = video_height();
            snprintf(st.host, sizeof(st.host), "%s", s_host);
            st.port = DB_VIDEO_PORT;
            ui_draw(&st);

            drawnMode = mode;
            drawnLink = linkNow;
            lastDraw = osGetTime();
        }

        gfxFlushBuffers();
        gfxSwapBuffers();
        gspWaitForVBlank();
    }

    if (padFd >= 0)
        net_close(padFd);
    video_stop();
    if (net_is_ready())
        socExit();
    gfxExit();
    return 0;
}
