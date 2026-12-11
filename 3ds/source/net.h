#pragma once

#include <stdbool.h>
#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

// Starts the 3DS network stack (SOC). Returns false when the Wi-Fi is off.
bool net_init(void);

// True after net_init succeeded. Safe to call from any thread.
bool net_is_ready(void);

// Blocking connect. Returns a socket or -1.
int net_connect(const char *host, int port);

// Return 0 when all bytes went out, -1 on error or timeout.
int net_send_all(int fd, const void *buf, size_t len);
int net_recv_all(int fd, void *buf, size_t len);

void net_close(int fd);

#ifdef __cplusplus
}
#endif
