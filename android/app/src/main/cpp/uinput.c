#include <jni.h>
#include <fcntl.h>
#include <stdio.h>
#include <linux/input.h>
#include <linux/uinput.h>
#include <string.h>
#include <sys/ioctl.h>
#include <unistd.h>

#ifndef BTN_DPAD_UP
#define BTN_DPAD_UP 0x220
#define BTN_DPAD_DOWN 0x221
#define BTN_DPAD_LEFT 0x222
#define BTN_DPAD_RIGHT 0x223
#endif

// Button order must match protocol.h / DB_BTN_*.
static const int KEYS[17] = {
    BTN_A,          // cross
    BTN_B,          // circle
    BTN_X,          // square
    BTN_Y,          // triangle
    BTN_TL,         // L1
    BTN_TR,         // R1
    BTN_TL2,        // L2
    BTN_TR2,        // R2
    BTN_THUMBL,     // L3
    BTN_THUMBR,     // R3
    BTN_SELECT,     // share
    BTN_START,      // options
    BTN_DPAD_UP,
    BTN_DPAD_DOWN,
    BTN_DPAD_LEFT,
    BTN_DPAD_RIGHT,
    BTN_MODE,       // PS button
};

static int g_fd = -1;
static int g_mask = 0;

static void emit(int fd, int type, int code, int value)
{
    struct input_event ev;
    memset(&ev, 0, sizeof(ev));
    ev.type = (unsigned short)type;
    ev.code = (unsigned short)code;
    ev.value = value;
    if (write(fd, &ev, sizeof(ev)) < 0) {
        // Ignore a single failed write; the link is checked on the Java side.
    }
}

JNIEXPORT jboolean JNICALL
Java_com_droidbrew_app_VirtualPad_nativeCreate(JNIEnv *env, jclass cls)
{
    (void)env;
    (void)cls;

    if (g_fd >= 0)
        return JNI_TRUE;

    int fd = open("/dev/uinput", O_WRONLY | O_NONBLOCK);
    if (fd < 0)
        return JNI_FALSE;

    if (ioctl(fd, UI_SET_EVBIT, EV_KEY) < 0 ||
        ioctl(fd, UI_SET_EVBIT, EV_ABS) < 0 ||
        ioctl(fd, UI_SET_EVBIT, EV_SYN) < 0) {
        close(fd);
        return JNI_FALSE;
    }

    for (int i = 0; i < 17; i++)
        ioctl(fd, UI_SET_KEYBIT, KEYS[i]);

    ioctl(fd, UI_SET_ABSBIT, ABS_X);
    ioctl(fd, UI_SET_ABSBIT, ABS_Y);
    ioctl(fd, UI_SET_ABSBIT, ABS_RX);
    ioctl(fd, UI_SET_ABSBIT, ABS_RY);

    struct uinput_user_dev dev;
    memset(&dev, 0, sizeof(dev));
    snprintf(dev.name, UINPUT_MAX_NAME_SIZE, "Wireless Controller");
    dev.id.bustype = BUS_USB;
    dev.id.vendor = 0x054c;  // Sony
    dev.id.product = 0x09cc; // DualShock 4
    dev.id.version = 0x8111;

    dev.absmin[ABS_X] = -32767;
    dev.absmax[ABS_X] = 32767;
    dev.absmin[ABS_Y] = -32767;
    dev.absmax[ABS_Y] = 32767;
    dev.absmin[ABS_RX] = -32767;
    dev.absmax[ABS_RX] = 32767;
    dev.absmin[ABS_RY] = -32767;
    dev.absmax[ABS_RY] = 32767;

    if (write(fd, &dev, sizeof(dev)) < 0) {
        close(fd);
        return JNI_FALSE;
    }
    if (ioctl(fd, UI_DEV_CREATE) < 0) {
        close(fd);
        return JNI_FALSE;
    }

    usleep(200 * 1000);
    g_fd = fd;
    g_mask = 0;
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_droidbrew_app_VirtualPad_nativeUpdate(JNIEnv *env, jclass cls, jint mask, jint lx, jint ly, jint rx, jint ry)
{
    (void)env;
    (void)cls;

    if (g_fd < 0)
        return;

    int changed = (int)mask ^ g_mask;
    if (changed) {
        for (int i = 0; i < 17; i++) {
            if (changed & (1 << i))
                emit(g_fd, EV_KEY, KEYS[i], (mask & (1 << i)) ? 1 : 0);
        }
        g_mask = (int)mask;
    }

    emit(g_fd, EV_ABS, ABS_X, lx);
    emit(g_fd, EV_ABS, ABS_Y, -ly);   // protocol: +Y is up
    emit(g_fd, EV_ABS, ABS_RX, rx);
    emit(g_fd, EV_ABS, ABS_RY, -ry);
    emit(g_fd, EV_SYN, SYN_REPORT, 0);
}

JNIEXPORT void JNICALL
Java_com_droidbrew_app_VirtualPad_nativeClose(JNIEnv *env, jclass cls)
{
    (void)env;
    (void)cls;

    if (g_fd < 0)
        return;

    ioctl(g_fd, UI_DEV_DESTROY);
    close(g_fd);
    g_fd = -1;
    g_mask = 0;
}
