// DroidBrew wire protocol, shared by the 3DS app and the Android app.
#pragma once

#define DB_VIDEO_PORT 5000
#define DB_INPUT_PORT 5001

// 4 byte hello. The 3DS sends it first on the video socket.
#define DB_MAGIC "DBR1"

// Video frame header (little endian, 8 bytes):
//   u32 payload_size, u16 width, u16 height, then payload_size bytes of JPEG.
#define DB_FRAME_HEADER 8
#define DB_MAX_FRAME (300 * 1024)
#define DB_MAX_W 400
#define DB_MAX_H 240

// Pad packet (little endian, packed, 18 bytes). The 3DS sends it 60 times a second.
#define DB_PAD_PACKET 18
#define DB_MODE_CONTROLLER 0
#define DB_MODE_TOUCH 1

// Button bits, PlayStation order.
#define DB_BTN_CROSS (1u << 0)    // 3DS A
#define DB_BTN_CIRCLE (1u << 1)   // 3DS B
#define DB_BTN_SQUARE (1u << 2)   // 3DS X
#define DB_BTN_TRIANGLE (1u << 3) // 3DS Y
#define DB_BTN_L1 (1u << 4)       // 3DS L
#define DB_BTN_R1 (1u << 5)       // 3DS R
#define DB_BTN_L2 (1u << 6)       // 3DS ZL
#define DB_BTN_R2 (1u << 7)       // 3DS ZR
#define DB_BTN_L3 (1u << 8)
#define DB_BTN_R3 (1u << 9)
#define DB_BTN_SHARE (1u << 10)   // 3DS SELECT
#define DB_BTN_OPTIONS (1u << 11) // 3DS START
#define DB_BTN_UP (1u << 12)
#define DB_BTN_DOWN (1u << 13)
#define DB_BTN_LEFT (1u << 14)
#define DB_BTN_RIGHT (1u << 15)
#define DB_BTN_PS (1u << 16)      // 3DS HOME
