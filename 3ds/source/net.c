#include "net.h"

#include <3ds.h>
#include <errno.h>
#include <malloc.h>
#include <netdb.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <stdio.h>
#include <string.h>
#include <sys/select.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <unistd.h>

#define SOC_BUF_SIZE (0x20000)

static u32 *s_socBuf = NULL;
static volatile bool s_ready = false;

bool net_init(void)
{
    if (s_ready)
        return true;

    s_socBuf = (u32 *)memalign(0x1000, SOC_BUF_SIZE);
    if (!s_socBuf)
        return false;

    if (R_FAILED(socInit(s_socBuf, SOC_BUF_SIZE))) {
        free(s_socBuf);
        s_socBuf = NULL;
        return false;
    }
    s_ready = true;
    return true;
}

bool net_is_ready(void)
{
    return s_ready;
}

int net_connect(const char *host, int port)
{
    char portStr[8];
    snprintf(portStr, sizeof(portStr), "%d", port);

    struct addrinfo hints;
    memset(&hints, 0, sizeof(hints));
    hints.ai_family = AF_INET;
    hints.ai_socktype = SOCK_STREAM;

    struct addrinfo *res = NULL;
    if (getaddrinfo(host, portStr, &hints, &res) != 0 || !res)
        return -1;

    int fd = socket(res->ai_family, res->ai_socktype, res->ai_protocol);
    if (fd < 0) {
        freeaddrinfo(res);
        return -1;
    }

    int one = 1;
    setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, &one, sizeof(one));

    if (connect(fd, res->ai_addr, res->ai_addrlen) < 0) {
        close(fd);
        freeaddrinfo(res);
        return -1;
    }
    freeaddrinfo(res);
    return fd;
}

int net_send_all(int fd, const void *buf, size_t len)
{
    const u8 *p = (const u8 *)buf;
    while (len > 0) {
        int n = send(fd, p, len, 0);
        if (n <= 0)
            return -1;
        p += n;
        len -= (size_t)n;
    }
    return 0;
}

int net_recv_all(int fd, void *buf, size_t len)
{
    u8 *p = (u8 *)buf;
    while (len > 0) {
        // A timeout stops a dead link from blocking the video thread forever.
        fd_set readSet;
        FD_ZERO(&readSet);
        FD_SET(fd, &readSet);
        struct timeval tv;
        tv.tv_sec = 5;
        tv.tv_usec = 0;

        int ready = select(fd + 1, &readSet, NULL, NULL, &tv);
        if (ready <= 0)
            return -1;

        int n = recv(fd, p, len, 0);
        if (n <= 0)
            return -1;
        p += n;
        len -= (size_t)n;
    }
    return 0;
}

void net_close(int fd)
{
    if (fd >= 0)
        close(fd);
}
