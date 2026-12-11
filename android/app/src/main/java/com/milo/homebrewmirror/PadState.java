package com.milo.homebrewmirror;

/** One snapshot of the 3DS controls, as sent by the 3DS app (16 byte packet). */
final class PadState {
    static final int A = 1, B = 1 << 1, X = 1 << 2, Y = 1 << 3;
    static final int L = 1 << 4, R = 1 << 5, ZL = 1 << 6, ZR = 1 << 7;
    static final int START = 1 << 8;
    static final int DUP = 1 << 9, DDOWN = 1 << 10, DLEFT = 1 << 11, DRIGHT = 1 << 12;

    static final PadState NEUTRAL = new PadState(0, 0, 0, 0, 0, 0);

    final int buttons;
    /** Sticks run from -127 to 127, positive y means up. */
    final int lx, ly, rx, ry;
    final int flags;

    PadState(int buttons, int lx, int ly, int rx, int ry, int flags) {
        this.buttons = buttons;
        this.lx = lx;
        this.ly = ly;
        this.rx = rx;
        this.ry = ry;
        this.flags = flags;
    }

    /** Returns null when the packet does not start with the expected magic byte. */
    static PadState parse(byte[] b) {
        if (b.length < 16 || (b[0] & 0xFF) != 0xA5) return null;
        int flags = b[1] & 0xFF;
        int buttons = (b[2] & 0xFF) | ((b[3] & 0xFF) << 8);
        return new PadState(buttons, b[4], b[5], b[6], b[7], flags);
    }

    boolean isNeutral() {
        return buttons == 0 && lx == 0 && ly == 0 && rx == 0 && ry == 0;
    }
}
