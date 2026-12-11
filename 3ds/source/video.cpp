#include "video.h"

#include <3ds.h>
#include <malloc.h>
#include <stdio.h>
#include <string.h>

#include "draw.h"
#include "jpgd.h"
#include "net.h"
#include "protocol.h"

#define FB_PIXELS (DB_MAX_W * DB_MAX_H)

typedef struct {
    int w;
    int h;
    u8 *rgb;
} FrameBuf;

static FrameBuf s_buf[2];
static int s_decIdx = 0;
static int s_readyIdx = -1;
static LightLock s_mtx;
static Thread s_thread = NULL;
static volatile bool s_run = false;
static volatile bool s_connected = false;
static volatile bool s_restart = false;
static char s_host[64] = "192.168.1.100";
static int s_port = DB_VIDEO_PORT;
static u8 *s_jpeg = NULL;

static void draw_idle_screen(void);

// There is no frame yet, so paint the idle screen at once: the console
// and the display are both up before video_start() runs.
__attribute__((constructor)) static void video_early_init(void)
{
    LightLock_Init(&s_mtx);
}

void video_show_idle(void)
{
    draw_idle_screen();
}

static volatile int s_frames = 0;
static volatile int s_fps = 0;
static volatile int s_w = 0;
static volatile int s_h = 0;

static void count_fps(void)
{
    static u64 lastTick = 0;
    static int inWindow = 0;

    u64 now = osGetTime();
    inWindow++;
    if (lastTick == 0)
        lastTick = now;
    if (now - lastTick >= 1000) {
        s_fps = (int)(inWindow * 1000 / (now - lastTick));
        lastTick = now;
        inWindow = 0;
    }
}

static void video_thread(void *arg)
{
    (void)arg;
    int fd = -1;
    u8 head[DB_FRAME_HEADER];
    char host[64];

    while (s_run) {
        // The network stack is started here, so the UI is on screen first.
        if (!net_is_ready()) {
            if (!net_init()) {
                svcSleepThread(1500000000LL);
                continue;
            }
        }

        LightLock_Lock(&s_mtx);
        strncpy(host, s_host, sizeof(host) - 1);
        host[sizeof(host) - 1] = '\0';
        LightLock_Unlock(&s_mtx);

        if (fd < 0) {
            s_connected = false;
            fd = net_connect(host, s_port);
            if (fd < 0) {
                svcSleepThread(1000000000LL);
                continue;
            }
            if (net_send_all(fd, DB_MAGIC, 4) < 0) {
                net_close(fd);
                fd = -1;
                continue;
            }
            s_connected = true;
        }

        if (net_recv_all(fd, head, sizeof(head)) < 0) {
            net_close(fd);
            fd = -1;
            s_connected = false;
            continue;
        }

        u32 len = (u32)head[0] | ((u32)head[1] << 8) | ((u32)head[2] << 16) | ((u32)head[3] << 24);
        int w = head[4] | (head[5] << 8);
        int h = head[6] | (head[7] << 8);

        if (len == 0 || len > DB_MAX_FRAME || w <= 0 || h <= 0 || w > DB_MAX_W || h > DB_MAX_H) {
            net_close(fd);
            fd = -1;
            s_connected = false;
            continue;
        }

        if (net_recv_all(fd, s_jpeg, len) < 0) {
            net_close(fd);
            fd = -1;
            s_connected = false;
            continue;
        }

        int jw = 0, jh = 0, comps = 0;
        u8 *rgb = jpgd::decompress_jpeg_image_from_memory(s_jpeg, (int)len, &jw, &jh, &comps, 3);
        if (!rgb)
            continue;

        if (jw > 0 && jh > 0 && (size_t)jw * jh <= FB_PIXELS) {
            memcpy(s_buf[s_decIdx].rgb, rgb, (size_t)jw * jh * 3);
            s_buf[s_decIdx].w = jw;
            s_buf[s_decIdx].h = jh;

            LightLock_Lock(&s_mtx);
            s_readyIdx = s_decIdx;
            s_decIdx = 1 - s_decIdx;
            LightLock_Unlock(&s_mtx);

            s_w = jw;
            s_h = jh;
            s_frames++;
            count_fps();
        }
        free(rgb);

        if (s_restart) {
            LightLock_Lock(&s_mtx);
            s_restart = false;
            LightLock_Unlock(&s_mtx);
            net_close(fd);
            fd = -1;
            s_connected = false;
        }
    }

    net_close(fd);
    s_connected = false;
}

void video_start(const char *host, int port)
{
    if (s_run)
        return;

    strncpy(s_host, host, sizeof(s_host) - 1);
    s_port = port;

    s_buf[0].rgb = (u8 *)memalign(16, FB_PIXELS * 3);
    s_buf[1].rgb = (u8 *)memalign(16, FB_PIXELS * 3);
    s_jpeg = (u8 *)memalign(16, DB_MAX_FRAME);
    if (!s_buf[0].rgb || !s_buf[1].rgb || !s_jpeg) {
        printf("Out of memory for the video buffers\n");
        return;
    }

    s_readyIdx = -1;
    s_run = true;

    s_thread = threadCreate(video_thread, NULL, 32 * 1024, 0x30, 0, false);
    if (!s_thread)
        printf("Could not start the video thread\n");
}

void video_stop(void)
{
    // The process is about to exit. Do not join: the receiver may sit in select().
    s_run = false;
}

void video_restart(const char *host)
{
    LightLock_Lock(&s_mtx);
    strncpy(s_host, host, sizeof(s_host) - 1);
    s_host[sizeof(s_host) - 1] = '\0';
    s_restart = true;
    LightLock_Unlock(&s_mtx);
}

bool video_connected(void) { return s_connected; }
int video_fps(void) { return s_fps; }
int video_width(void) { return s_w; }
int video_height(void) { return s_h; }

static void draw_idle_screen(void)
{
    u8 *fb = gfxGetFramebuffer(GFX_TOP, GFX_LEFT, NULL, NULL);
    if (!fb)
        return;

    char host[64];
    LightLock_Lock(&s_mtx);
    strncpy(host, s_host, sizeof(host) - 1);
    host[sizeof(host) - 1] = '\0';
    LightLock_Unlock(&s_mtx);

    char line[80];
    draw_background(fb, DB_MAX_W, DB_MAX_H);

    draw_text(fb, DB_MAX_W, DB_MAX_H, 16, 14, "DROIDBREW", 2, 0x7FB2E5);

    const char *title = "DEVICE NOT CONNECTED";
    int tw = draw_text_width(title, 3);
    draw_text(fb, DB_MAX_W, DB_MAX_H, (DB_MAX_W - tw) / 2, 78, title, 3, 0xEAF2FF);

    snprintf(line, sizeof(line), "PHONE IP %s", host);
    int iw = draw_text_width(line, 2);
    draw_text(fb, DB_MAX_W, DB_MAX_H, (DB_MAX_W - iw) / 2, 120, line, 2, 0x9FC3E8);

    const char *a = "OPEN THE PHONE APP";
    int aw = draw_text_width(a, 2);
    draw_text(fb, DB_MAX_W, DB_MAX_H, (DB_MAX_W - aw) / 2, 162, a, 2, 0x6E8FC0);

    const char *b = "AND PRESS START";
    int bw = draw_text_width(b, 2);
    draw_text(fb, DB_MAX_W, DB_MAX_H, (DB_MAX_W - bw) / 2, 186, b, 2, 0x6E8FC0);
}

void video_blit_top(void)
{
    static int mapX[DB_MAX_W];
    static int mapW = 0, mapDw = 0;
    u8 *fb = gfxGetFramebuffer(GFX_TOP, GFX_LEFT, NULL, NULL);
    if (!fb)
        return;

    LightLock_Lock(&s_mtx);
    int idx = s_readyIdx;
    if (idx < 0) {
        LightLock_Unlock(&s_mtx);
        // Paint every frame: the 3DS may flip to a buffer we never drew in.
        draw_idle_screen();
        return;
    }

    int w = s_buf[idx].w;
    int h = s_buf[idx].h;
    if (w <= 0 || h <= 0) {
        LightLock_Unlock(&s_mtx);
        return;
    }

    int dw = DB_MAX_W;
    int dh = h * DB_MAX_W / w;
    if (dh > DB_MAX_H) {
        dh = DB_MAX_H;
        dw = w * DB_MAX_H / h;
    }
    int ox = (DB_MAX_W - dw) / 2;
    int oy = (DB_MAX_H - dh) / 2;

    if (mapW != w || mapDw != dw) {
        for (int x = 0; x < dw; x++)
            mapX[x] = x * w / dw;
        mapW = w;
        mapDw = dw;
    }

    memset(fb, 0, DB_MAX_W * DB_MAX_H * 3);
    for (int y = 0; y < dh; y++) {
        const u8 *src = s_buf[idx].rgb + (size_t)(y * h / dh) * (size_t)w * 3;
        u8 *dst = fb + ((size_t)(y + oy) * DB_MAX_W + ox) * 3;
        for (int x = 0; x < dw; x++) {
            const u8 *p = src + (size_t)mapX[x] * 3;
            dst[0] = p[2]; // BGR8 framebuffer
            dst[1] = p[1];
            dst[2] = p[0];
            dst += 3;
        }
    }
    LightLock_Unlock(&s_mtx);
}
