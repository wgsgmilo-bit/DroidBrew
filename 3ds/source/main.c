/*
 * Android Homebrew Mirror - 3DS client
 *
 * Connects to the Android Homebrew Mirror app over Wi-Fi (TCP port 5555),
 * shows the phone screen on the top screen (400x240 JPEG frames) and sends
 * the 3DS controls back to the phone.
 *
 * Controls
 *   Circle Pad         left stick
 *   C-Stick (New 3DS)  right stick (camera)
 *   Touch Controls     bottom screen acts as the right stick (works on old 3DS)
 *   SELECT             switch between controller controls and touch controls
 *   L+R+START+SELECT   disconnect
 *
 * Wire format (all little endian)
 *   phone -> 3DS : u32 magic 'AHMM' (0x4D4D4841), u32 length, JPEG bytes
 *   3DS -> phone : 16 byte InputPacket (see below), sent ~60 times a second
 */

#include <3ds.h>

#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <malloc.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <poll.h>
#include <setjmp.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <unistd.h>

#include <jpeglib.h>

#define PORT          5555
#define TOP_W         400
#define TOP_H         240
#define SOC_ALIGN     0x1000
#define SOC_BUFFERSIZE 0x100000
#define RX_SIZE       (512 * 1024)
#define MAX_FRAME     (256 * 1024)
#define FRAME_MAGIC   0x4D4D4841u
#define INPUT_MAGIC   0xA5

#define CFG_DIR  "sdmc:/3ds/AndroidHomebrewMirror"
#define CFG_FILE CFG_DIR "/ip.txt"

/* Bottom screen "touch pad" (console rows 11..29, columns 3..38) in pixels */
#define PAD_CX    160
#define PAD_CY    156
#define PAD_HALFX 144
#define PAD_HALFY 76

enum {
	BTN_A = 1 << 0,
	BTN_B = 1 << 1,
	BTN_X = 1 << 2,
	BTN_Y = 1 << 3,
	BTN_L = 1 << 4,
	BTN_R = 1 << 5,
	BTN_ZL = 1 << 6,
	BTN_ZR = 1 << 7,
	BTN_START = 1 << 8,
	BTN_DUP = 1 << 9,
	BTN_DDOWN = 1 << 10,
	BTN_DLEFT = 1 << 11,
	BTN_DRIGHT = 1 << 12,
};

enum {
	FLAG_TOUCH_MODE = 1 << 0,
	FLAG_NEW_3DS = 1 << 1,
};

typedef struct __attribute__((packed)) {
	u8  magic;
	u8  flags;
	u16 buttons;
	s8  lx, ly, rx, ry; /* -127..127, positive y = up */
	u16 tx, ty;         /* raw touch position */
	u8  touching;
	u8  reserved[3];
} InputPacket;

_Static_assert(sizeof(InputPacket) == 16, "InputPacket must be 16 bytes");

static u8 rxbuf[RX_SIZE];

/* ------------------------------------------------------------------ */
/* Small helpers                                                       */
/* ------------------------------------------------------------------ */

static int clamp127(int v) {
	if (v > 127) return 127;
	if (v < -127) return -127;
	return v;
}

static int clampi(int v, int lo, int hi) {
	if (v < lo) return lo;
	if (v > hi) return hi;
	return v;
}

static int stick_axis(int v, int range) {
	int s = clamp127(v * 127 / range);
	if (s > -10 && s < 10) return 0;
	return s;
}

static void load_ip(char *ip, size_t n) {
	ip[0] = 0;
	FILE *f = fopen(CFG_FILE, "r");
	if (!f) return;
	if (fgets(ip, (int)n, f)) {
		size_t l = strlen(ip);
		while (l && (ip[l - 1] == '\n' || ip[l - 1] == '\r' || ip[l - 1] == ' ')) ip[--l] = 0;
	}
	fclose(f);
}

static void save_ip(const char *ip) {
	mkdir("sdmc:/3ds", 0777);
	mkdir(CFG_DIR, 0777);
	FILE *f = fopen(CFG_FILE, "w");
	if (!f) return;
	fprintf(f, "%s\n", ip);
	fclose(f);
}

static bool ask_ip(char *ip, size_t n) {
	SwkbdState kb;
	char buf[32];
	strncpy(buf, ip, sizeof buf);
	buf[sizeof buf - 1] = 0;

	swkbdInit(&kb, SWKBD_TYPE_NORMAL, 2, 15);
	swkbdSetHintText(&kb, "Phone IP, like 192.168.1.23");
	swkbdSetInitialText(&kb, buf);
	SwkbdButton b = swkbdInputText(&kb, buf, sizeof buf);
	if (b != SWKBD_BUTTON_CONFIRM) return false;

	/* trim spaces */
	char *s = buf;
	while (*s == ' ') s++;
	size_t l = strlen(s);
	while (l && s[l - 1] == ' ') s[--l] = 0;

	strncpy(ip, s, n);
	ip[n - 1] = 0;
	return ip[0] != 0;
}

/* ------------------------------------------------------------------ */
/* Top screen drawing (raw framebuffer, BGR8, rotated 90 degrees)      */
/* ------------------------------------------------------------------ */

static inline void put_px(u8 *fb, int x, int y, u8 r, u8 g, u8 b) {
	u8 *p = fb + (x * TOP_H + (TOP_H - 1 - y)) * 3;
	p[0] = b;
	p[1] = g;
	p[2] = r;
}

static void fill_rect(u8 *fb, int x0, int y0, int x1, int y1, u8 r, u8 g, u8 b) {
	x0 = clampi(x0, 0, TOP_W);
	x1 = clampi(x1, 0, TOP_W);
	y0 = clampi(y0, 0, TOP_H);
	y1 = clampi(y1, 0, TOP_H);
	for (int x = x0; x < x1; x++)
		for (int y = y0; y < y1; y++) put_px(fb, x, y, r, g, b);
}

/* Idle picture shown before a phone is connected: phone -> 3DS */
static void paint_idle_top(void) {
	u8 *fb = gfxGetFramebuffer(GFX_TOP, GFX_LEFT, NULL, NULL);
	for (int y = 0; y < TOP_H; y++) {
		int t = y * 255 / (TOP_H - 1);
		u8 r = (u8)(18 + (10 - 18) * t / 255);
		u8 g = (u8)(32 + (120 - 32) * t / 255);
		u8 b = (u8)(56 + (110 - 56) * t / 255);
		for (int x = 0; x < TOP_W; x++) put_px(fb, x, y, r, g, b);
	}
	/* phone */
	fill_rect(fb, 92, 56, 152, 184, 240, 244, 248);
	fill_rect(fb, 98, 68, 146, 168, 20, 40, 70);
	fill_rect(fb, 118, 172, 126, 178, 160, 170, 185);
	/* android face */
	fill_rect(fb, 108, 100, 114, 106, 61, 220, 132);
	fill_rect(fb, 130, 100, 136, 106, 61, 220, 132);
	fill_rect(fb, 112, 118, 132, 122, 61, 220, 132);
	/* arrow */
	fill_rect(fb, 176, 112, 216, 128, 255, 190, 60);
	for (int i = 0; i < 20; i++) fill_rect(fb, 216 + i, 100 + i, 217 + i, 140 - i, 255, 190, 60);
	/* 3DS */
	fill_rect(fb, 256, 48, 328, 188, 214, 40, 57);
	fill_rect(fb, 264, 56, 320, 108, 20, 40, 70);
	fill_rect(fb, 264, 124, 320, 176, 30, 56, 96);
	fill_rect(fb, 256, 114, 328, 117, 120, 20, 30);
}

/* ------------------------------------------------------------------ */
/* JPEG decoding straight into the top screen framebuffer              */
/* ------------------------------------------------------------------ */

struct jpeg_err {
	struct jpeg_error_mgr pub;
	jmp_buf jb;
};

static void jpeg_fail(j_common_ptr c) {
	struct jpeg_err *e = (struct jpeg_err *)c->err;
	longjmp(e->jb, 1);
}

static bool decode_jpeg(const u8 *data, size_t len) {
	struct jpeg_decompress_struct cinfo;
	struct jpeg_err jerr;
	static u8 row[TOP_W * 3];

	cinfo.err = jpeg_std_error(&jerr.pub);
	jerr.pub.error_exit = jpeg_fail;
	if (setjmp(jerr.jb)) {
		jpeg_destroy_decompress(&cinfo);
		return false;
	}

	jpeg_create_decompress(&cinfo);
	jpeg_mem_src(&cinfo, data, (unsigned long)len);
	jpeg_read_header(&cinfo, TRUE);
	cinfo.out_color_space = JCS_RGB;
	cinfo.dct_method = JDCT_IFAST;
	cinfo.do_fancy_upsampling = FALSE;
	jpeg_start_decompress(&cinfo);

	if (cinfo.output_width > TOP_W || cinfo.output_height > TOP_H || cinfo.output_components != 3) {
		jpeg_abort_decompress(&cinfo);
		jpeg_destroy_decompress(&cinfo);
		return false;
	}

	u8 *fb = gfxGetFramebuffer(GFX_TOP, GFX_LEFT, NULL, NULL);
	JSAMPROW rp = row;
	int w = (int)cinfo.output_width;
	while (cinfo.output_scanline < cinfo.output_height) {
		int y = (int)cinfo.output_scanline;
		if (jpeg_read_scanlines(&cinfo, &rp, 1) != 1) break;
		for (int x = 0; x < w; x++) put_px(fb, x, y, row[x * 3], row[x * 3 + 1], row[x * 3 + 2]);
	}
	jpeg_finish_decompress(&cinfo);
	jpeg_destroy_decompress(&cinfo);
	return true;
}

/* ------------------------------------------------------------------ */
/* Networking                                                          */
/* ------------------------------------------------------------------ */

static int connect_phone(const char *ip, char *err, size_t errn) {
	struct sockaddr_in sa;
	memset(&sa, 0, sizeof sa);
	sa.sin_family = AF_INET;
	sa.sin_port = htons(PORT);
	if (!inet_aton(ip, &sa.sin_addr)) {
		snprintf(err, errn, "That is not a valid IP");
		return -1;
	}

	int fd = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
	if (fd < 0) {
		snprintf(err, errn, "Network is not ready");
		return -1;
	}
	fcntl(fd, F_SETFL, fcntl(fd, F_GETFL, 0) | O_NONBLOCK);

	int r = connect(fd, (struct sockaddr *)&sa, sizeof sa);
	if (r < 0 && errno != EINPROGRESS) {
		snprintf(err, errn, "Connect failed (%d)", errno);
		close(fd);
		return -1;
	}
	if (r < 0) {
		struct pollfd pfd;
		pfd.fd = fd;
		pfd.events = POLLOUT;
		pfd.revents = 0;
		int waited = 0;
		for (;;) {
			int p = poll(&pfd, 1, 100);
			if (p > 0) break;
			waited += 100;
			if (waited >= 6000 || !aptMainLoop()) {
				snprintf(err, errn, "Timed out. Is the app on?");
				close(fd);
				return -1;
			}
		}
		int soerr = 0;
		socklen_t sl = sizeof soerr;
		getsockopt(fd, SOL_SOCKET, SO_ERROR, &soerr, &sl);
		if (soerr || (pfd.revents & (POLLERR | POLLHUP))) {
			snprintf(err, errn, "Phone refused the connection");
			close(fd);
			return -1;
		}
	}

	int one = 1;
	setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, &one, sizeof one);
	return fd;
}

/* ------------------------------------------------------------------ */
/* Bottom screen text UI                                               */
/* ------------------------------------------------------------------ */

static void draw_menu(const char *ip, const char *msg, bool isNew) {
	consoleClear();
	printf("\x1b[1;1H\x1b[36;1m ANDROID HOMEBREW MIRROR\x1b[0m\n");
	printf(" Stream your Android screen to 3DS\n\n");
	printf(" Console: %s\n", isNew ? "New 3DS (C-Stick works)" : "Old 3DS (use touch camera)");
	printf(" Phone IP: \x1b[33;1m%s\x1b[0m\n\n", ip[0] ? ip : "(not set)");
	printf(" \x1b[32;1mA\x1b[0m connect    \x1b[32;1mX\x1b[0m change IP\n");
	printf(" \x1b[32;1mSTART\x1b[0m quit\n\n");
	printf(" 1. On the phone open the app and\n    tap Start streaming.\n");
	printf(" 2. Press X and type the IP it shows.\n");
	printf(" 3. Press A. Phone and 3DS need the\n    same Wi-Fi.\n");
	if (msg[0]) printf("\n \x1b[31;1m%s\x1b[0m\n", msg);
}

static void draw_hud(const char *ip, bool touchMode, bool isNew) {
	consoleClear();
	printf("\x1b[1;1H\x1b[36;1m ANDROID HOMEBREW MIRROR\x1b[0m");
	printf("\x1b[2;1H Phone: %s", ip);
	if (!touchMode) {
		printf("\x1b[5;1H\x1b[32;1m == CONTROLLER CONTROLS ==\x1b[0m");
		printf("\x1b[7;1H Circle Pad = left stick");
		printf("\x1b[8;1H C-Stick    = right stick%s", isNew ? "" : " (New 3DS)");
		printf("\x1b[9;1H A B X Y, D-Pad, L, R, START");
		printf("\x1b[10;1H ZL and ZR = New 3DS only");
		printf("\x1b[13;1H \x1b[33;1mSELECT\x1b[0m = switch to TOUCH CONTROLS");
		printf("\x1b[14;1H          (move the camera with the");
		printf("\x1b[15;1H           bottom screen)");
		printf("\x1b[18;1H L+R+START+SELECT = disconnect");
	} else {
		printf("\x1b[4;1H\x1b[35;1m == TOUCH CONTROLS ==\x1b[0m");
		printf("\x1b[6;1H Drag inside the box to move the");
		printf("\x1b[7;1H camera (acts as the right stick).");
		printf("\x1b[8;1H \x1b[33;1mSELECT\x1b[0m = back to CONTROLLER controls");
		printf("\x1b[10;2H+------------------------------------+");
		for (int r = 11; r <= 29; r++) printf("\x1b[%d;2H|\x1b[%d;39H|", r, r);
		printf("\x1b[30;2H+------------------------------------+");
	}
}

static void draw_status(int fps, bool gotFrame) {
	if (gotFrame)
		printf("\x1b[3;1H Connected   FPS: %-3d        ", fps);
	else
		printf("\x1b[3;1H Connected, waiting for video ");
}

static void draw_marker(int *mc, int *mr, bool touching, int px, int py) {
	int nc = -1, nr = -1;
	if (touching) {
		nc = clampi(px / 8 + 1, 3, 38);
		nr = clampi(py / 8 + 1, 11, 29);
	}
	if (nc == *mc && nr == *mr) return;
	if (*mc > 0) printf("\x1b[%d;%dH ", *mr, *mc);
	if (nc > 0) printf("\x1b[%d;%dH\x1b[35;1m+\x1b[0m", nr, nc);
	*mc = nc;
	*mr = nr;
}

/* ------------------------------------------------------------------ */
/* One streaming session                                               */
/* ------------------------------------------------------------------ */

static void session(int fd, const char *ip, bool isNew) {
	size_t rx_len = 0;
	bool touchMode = false;
	bool dirtyHud = true;
	bool gotFrame = false;
	bool dead = false;
	int frames = 0, fps = 0;
	int markC = -1, markR = -1;
	InputPacket last;
	memset(&last, 0, sizeof last);
	u64 lastSend = 0;
	u64 fpsStart = osGetTime();

	paint_idle_top();

	while (aptMainLoop() && !dead) {
		hidScanInput();
		irrstScanInput();
		u32 kd = hidKeysDown();
		u32 kh = hidKeysHeld();

		const u32 combo = KEY_L | KEY_R | KEY_START | KEY_SELECT;
		if ((kh & combo) == combo) break;
		if (kd & KEY_SELECT) {
			touchMode = !touchMode;
			dirtyHud = true;
		}

		circlePosition cp, cs;
		touchPosition tp;
		cp.dx = cp.dy = cs.dx = cs.dy = 0;
		tp.px = tp.py = 0;
		hidCircleRead(&cp);
		irrstCstickRead(&cs);
		hidTouchRead(&tp);
		bool touching = (kh & KEY_TOUCH) != 0;

		InputPacket p;
		memset(&p, 0, sizeof p);
		p.magic = INPUT_MAGIC;
		p.flags = (touchMode ? FLAG_TOUCH_MODE : 0) | (isNew ? FLAG_NEW_3DS : 0);
		if (kh & KEY_A) p.buttons |= BTN_A;
		if (kh & KEY_B) p.buttons |= BTN_B;
		if (kh & KEY_X) p.buttons |= BTN_X;
		if (kh & KEY_Y) p.buttons |= BTN_Y;
		if (kh & KEY_L) p.buttons |= BTN_L;
		if (kh & KEY_R) p.buttons |= BTN_R;
		if (kh & KEY_ZL) p.buttons |= BTN_ZL;
		if (kh & KEY_ZR) p.buttons |= BTN_ZR;
		if (kh & KEY_START) p.buttons |= BTN_START;
		if (kh & KEY_DUP) p.buttons |= BTN_DUP;
		if (kh & KEY_DDOWN) p.buttons |= BTN_DDOWN;
		if (kh & KEY_DLEFT) p.buttons |= BTN_DLEFT;
		if (kh & KEY_DRIGHT) p.buttons |= BTN_DRIGHT;

		p.lx = (s8)stick_axis(cp.dx, 150);
		p.ly = (s8)stick_axis(cp.dy, 150);
		p.rx = (s8)stick_axis(cs.dx, 140);
		p.ry = (s8)stick_axis(cs.dy, 140);
		if (touchMode && touching && p.rx == 0 && p.ry == 0) {
			p.rx = (s8)clamp127((tp.px - PAD_CX) * 127 / PAD_HALFX);
			p.ry = (s8)clamp127((PAD_CY - tp.py) * 127 / PAD_HALFY);
		}
		p.tx = tp.px;
		p.ty = tp.py;
		p.touching = touching ? 1 : 0;

		u64 now = osGetTime();
		if (memcmp(&p, &last, sizeof p) != 0 || now - lastSend >= 100) {
			ssize_t n = send(fd, &p, sizeof p, 0);
			if (n == (ssize_t)sizeof p) {
				last = p;
				lastSend = now;
			} else if (n < 0 && errno != EWOULDBLOCK && errno != EAGAIN) {
				dead = true;
			}
		}

		/* receive everything the phone has sent */
		for (int i = 0; i < 8 && rx_len < RX_SIZE; i++) {
			ssize_t n = recv(fd, rxbuf + rx_len, RX_SIZE - rx_len, 0);
			if (n > 0) {
				rx_len += (size_t)n;
				continue;
			}
			if (n == 0 || (errno != EWOULDBLOCK && errno != EAGAIN)) dead = true;
			break;
		}

		/* find the newest complete frame, skip older ones to stay low latency */
		size_t pos = 0, foff = 0, flen = 0;
		bool have = false;
		while (rx_len - pos >= 8) {
			u32 magic, len;
			memcpy(&magic, rxbuf + pos, 4);
			memcpy(&len, rxbuf + pos + 4, 4);
			if (magic != FRAME_MAGIC || len == 0 || len > MAX_FRAME) {
				dead = true;
				break;
			}
			if (rx_len - pos < 8 + (size_t)len) break;
			foff = pos + 8;
			flen = len;
			have = true;
			pos += 8 + (size_t)len;
		}
		if (have && decode_jpeg(rxbuf + foff, flen)) {
			frames++;
			if (!gotFrame) {
				gotFrame = true;
				dirtyHud = true;
			}
		}
		if (pos > 0) {
			memmove(rxbuf, rxbuf + pos, rx_len - pos);
			rx_len -= pos;
		}

		/* bottom screen */
		if (dirtyHud) {
			draw_hud(ip, touchMode, isNew);
			draw_status(fps, gotFrame);
			markC = markR = -1;
			dirtyHud = false;
		}
		if (now - fpsStart >= 1000) {
			fps = frames;
			frames = 0;
			fpsStart = now;
			draw_status(fps, gotFrame);
		}
		if (touchMode) draw_marker(&markC, &markR, touching, tp.px, tp.py);

		gfxFlushBuffers();
		gfxSwapBuffers();
		gspWaitForVBlank();
	}
}

/* ------------------------------------------------------------------ */
/* Start screen                                                        */
/* ------------------------------------------------------------------ */

static int menu(char *ip, size_t ipn, const char *msg, bool isNew) {
	paint_idle_top();
	if (!ip[0]) {
		draw_menu(ip, msg, isNew);
		gfxFlushBuffers();
		gfxSwapBuffers();
		ask_ip(ip, ipn);
		paint_idle_top();
	}
	draw_menu(ip, msg, isNew);

	while (aptMainLoop()) {
		hidScanInput();
		u32 kd = hidKeysDown();
		if ((kd & KEY_A) && ip[0]) return 1;
		if (kd & (KEY_X | KEY_A)) {
			ask_ip(ip, ipn);
			paint_idle_top();
			draw_menu(ip, msg, isNew);
		}
		if (kd & KEY_START) return 0;
		gfxFlushBuffers();
		gfxSwapBuffers();
		gspWaitForVBlank();
	}
	return 0;
}

int main(void) {
	gfxInitDefault();
	gfxSetDoubleBuffering(GFX_TOP, false);
	consoleInit(GFX_BOTTOM, NULL);
	irrstInit();

	bool isNew = false;
	APT_CheckNew3DS(&isNew);
	if (isNew) osSetSpeedupEnable(true);

	u32 *socbuf = (u32 *)memalign(SOC_ALIGN, SOC_BUFFERSIZE);
	bool socOk = socbuf && R_SUCCEEDED(socInit(socbuf, SOC_BUFFERSIZE));

	if (!socOk) {
		paint_idle_top();
		printf("\x1b[1;1H Could not start networking.\n Press START to exit.\n");
		while (aptMainLoop()) {
			hidScanInput();
			if (hidKeysDown() & KEY_START) break;
			gfxFlushBuffers();
			gfxSwapBuffers();
			gspWaitForVBlank();
		}
	} else {
		char ip[32];
		char msgbuf[64];
		const char *msg = "";
		load_ip(ip, sizeof ip);

		while (aptMainLoop()) {
			if (!menu(ip, sizeof ip, msg, isNew)) break;

			draw_menu(ip, "Connecting...", isNew);
			gfxFlushBuffers();
			gfxSwapBuffers();

			char err[48] = "";
			int fd = connect_phone(ip, err, sizeof err);
			if (fd < 0) {
				snprintf(msgbuf, sizeof msgbuf, "%s", err);
				msg = msgbuf;
				continue;
			}
			save_ip(ip);
			session(fd, ip, isNew);
			close(fd);
			msg = "Disconnected.";
		}
		socExit();
	}

	free(socbuf);
	irrstExit();
	gfxExit();
	return 0;
}
