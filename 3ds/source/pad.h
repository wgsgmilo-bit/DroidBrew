#pragma once

#include <stdint.h>

#include "protocol.h"

typedef struct __attribute__((packed)) {
    uint16_t buttons;
    int16_t lx;   // circle pad, -32767..32767
    int16_t ly;
    int16_t rx;   // C-stick or touch camera, -32767..32767
    int16_t ry;
    uint8_t mode;   // DB_MODE_*
    uint8_t flags;  // bit 0: touch screen held
    int16_t tx;     // last touch position
    int16_t ty;
    uint16_t seq;
} PadPacket;

_Static_assert(sizeof(PadPacket) == DB_PAD_PACKET, "pad packet must be 18 bytes");

// True when the C-stick or a Circle Pad Pro answers.
bool pad_init(void);
bool pad_has_cstick(void);

// Reads the 3DS input and fills the packet for the given mode.
void pad_read(PadPacket *p, int mode);
