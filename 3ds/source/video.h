#pragma once

#include <stdbool.h>

#ifdef __cplusplus
extern "C" {
#endif

// Starts the video receiver thread. It reconnects by itself.
void video_start(const char *host, int port);
void video_stop(void);

// Use a different phone address without restarting the app.
void video_restart(const char *host);

bool video_connected(void);
int video_fps(void);
int video_width(void);
int video_height(void);

// Copies the newest decoded frame to the top screen.
void video_blit_top(void);

// Paints "device not connected" on the top screen. Safe before video_start().
void video_show_idle(void);

#ifdef __cplusplus
}
#endif
