package com.milo.homebrewmirror;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/**
 * Where each 3DS control sits on the phone screen. Positions are fractions of the screen
 * (so they survive different resolutions) and are edited with the on-screen layout editor.
 */
final class ControlLayout {

    static final class Spot {
        final String id;
        final String label;
        final int bit;        // PadState bit for buttons, 0 for sticks
        final boolean stick;
        float x, y;           // 0..1 of the screen
        float r;              // sticks only: radius as a fraction of the shorter screen side
        boolean swipe;        // right stick only: drag like a camera swipe instead of a joystick

        Spot(String id, String label, int bit, boolean stick, float x, float y, float r) {
            this.id = id;
            this.label = label;
            this.bit = bit;
            this.stick = stick;
            this.x = x;
            this.y = y;
            this.r = r;
        }
    }

    private static final String PREFS = "layout";

    static List<Spot> defaults() {
        List<Spot> l = new ArrayList<>();
        l.add(new Spot("LS", "MOVE", 0, true, 0.14f, 0.68f, 0.12f));
        Spot rs = new Spot("RS", "CAMERA", 0, true, 0.78f, 0.45f, 0.22f);
        rs.swipe = true;
        l.add(rs);
        l.add(new Spot("A", "A", PadState.A, false, 0.93f, 0.66f, 0));
        l.add(new Spot("B", "B", PadState.B, false, 0.87f, 0.82f, 0));
        l.add(new Spot("X", "X", PadState.X, false, 0.87f, 0.50f, 0));
        l.add(new Spot("Y", "Y", PadState.Y, false, 0.81f, 0.66f, 0));
        l.add(new Spot("L", "L", PadState.L, false, 0.06f, 0.10f, 0));
        l.add(new Spot("R", "R", PadState.R, false, 0.94f, 0.10f, 0));
        l.add(new Spot("ZL", "ZL", PadState.ZL, false, 0.16f, 0.10f, 0));
        l.add(new Spot("ZR", "ZR", PadState.ZR, false, 0.84f, 0.10f, 0));
        l.add(new Spot("START", "START", PadState.START, false, 0.55f, 0.08f, 0));
        l.add(new Spot("UP", "UP", PadState.DUP, false, 0.30f, 0.50f, 0));
        l.add(new Spot("DOWN", "DOWN", PadState.DDOWN, false, 0.30f, 0.86f, 0));
        l.add(new Spot("LEFT", "LEFT", PadState.DLEFT, false, 0.24f, 0.68f, 0));
        l.add(new Spot("RIGHT", "RIGHT", PadState.DRIGHT, false, 0.36f, 0.68f, 0));
        return l;
    }

    static List<Spot> load(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        List<Spot> l = defaults();
        for (Spot s : l) {
            s.x = p.getFloat(s.id + "_x", s.x);
            s.y = p.getFloat(s.id + "_y", s.y);
            if (s.stick) s.r = p.getFloat(s.id + "_r", s.r);
            if (s.id.equals("RS")) s.swipe = p.getBoolean("RS_swipe", s.swipe);
        }
        return l;
    }

    static void save(Context c, List<Spot> l) {
        SharedPreferences.Editor e = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        for (Spot s : l) {
            e.putFloat(s.id + "_x", s.x);
            e.putFloat(s.id + "_y", s.y);
            if (s.stick) e.putFloat(s.id + "_r", s.r);
            if (s.id.equals("RS")) e.putBoolean("RS_swipe", s.swipe);
        }
        e.apply();
    }

    static void reset(Context c) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply();
    }
}
