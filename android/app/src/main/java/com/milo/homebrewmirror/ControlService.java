package com.milo.homebrewmirror;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PointF;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns the 3DS controls into touches on this phone. Buttons become held taps, sticks become
 * held drags, and the right stick can also act like a camera swipe. Every control has a spot on
 * the screen that you place with the layout editor (an overlay drawn on top of your game).
 */
public class ControlService extends AccessibilityService {

    static volatile ControlService instance;

    private static final long SEG_MS = 50;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile PadState pad = PadState.NEUTRAL;
    private List<ControlLayout.Spot> spots = new ArrayList<>();
    private Map<String, Active> active = new HashMap<>();
    private boolean inFlight;
    private boolean editing;
    private EditorView editor;
    private float swipeX, swipeY;
    private long lastStep;

    private static final class Active {
        final GestureDescription.StrokeDescription stroke;
        final float x, y;

        Active(GestureDescription.StrokeDescription stroke, float x, float y) {
            this.stroke = stroke;
            this.x = x;
            this.y = y;
        }
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            handler.postDelayed(this, 20);
            if (!inFlight) step();
        }
    };

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        spots = ControlLayout.load(this);
        lastStep = SystemClock.uptimeMillis();
        handler.post(tick);
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        shutdown();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        shutdown();
        super.onDestroy();
    }

    private void shutdown() {
        if (instance == this) instance = null;
        handler.removeCallbacksAndMessages(null);
        hideEditor();
        active.clear();
        inFlight = false;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // not used
    }

    @Override
    public void onInterrupt() {
        active.clear();
        inFlight = false;
    }

    // ------------------------------------------------------------------ input from the 3DS

    void setPad(PadState p) {
        pad = p == null ? PadState.NEUTRAL : p;
    }

    private void step() {
        long now = SystemClock.uptimeMillis();
        float dt = Math.min(0.1f, (now - lastStep) / 1000f);
        lastStep = now;
        if (editing) return;

        PadState p = pad;
        DisplayMetrics dm = new DisplayMetrics();
        ((WindowManager) getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(dm);
        float w = dm.widthPixels, h = dm.heightPixels, m = Math.min(w, h);

        Map<String, PointF> want = new LinkedHashMap<>();
        Map<String, PointF> starts = new HashMap<>();
        for (ControlLayout.Spot s : spots) {
            float cx = s.x * w, cy = s.y * h;
            if (s.stick) {
                boolean left = s.id.equals("LS");
                int ax = left ? p.lx : p.rx;
                int ay = left ? p.ly : p.ry;
                float rad = s.r * m;
                starts.put(s.id, new PointF(cx, cy));
                if (s.swipe) {
                    if (ax == 0 && ay == 0) {
                        swipeX = 0;
                        swipeY = 0;
                        continue;
                    }
                    swipeX += ax / 127f * rad * 3f * dt;
                    swipeY -= ay / 127f * rad * 3f * dt;
                    if (Math.hypot(swipeX, swipeY) > rad) {
                        // reached the edge of the swipe area: lift the finger, start again from the middle
                        swipeX = 0;
                        swipeY = 0;
                        continue;
                    }
                    want.put(s.id, new PointF(cx + swipeX, cy + swipeY));
                } else if (ax != 0 || ay != 0) {
                    want.put(s.id, new PointF(cx + ax / 127f * rad, cy - ay / 127f * rad));
                }
            } else if ((p.buttons & s.bit) != 0) {
                PointF pt = new PointF(cx, cy);
                starts.put(s.id, pt);
                want.put(s.id, pt);
            }
        }

        GestureDescription.Builder gb = new GestureDescription.Builder();
        Map<String, Active> next = new HashMap<>();
        int count = 0;

        for (Map.Entry<String, PointF> e : want.entrySet()) {
            if (count >= 9) break;
            String id = e.getKey();
            PointF t = e.getValue();
            Active a = active.get(id);
            Path path = new Path();
            GestureDescription.StrokeDescription sd;
            if (a == null) {
                PointF st = starts.get(id);
                if (st == null) st = t;
                path.moveTo(st.x, st.y);
                if (st.x != t.x || st.y != t.y) path.lineTo(t.x, t.y);
                sd = new GestureDescription.StrokeDescription(path, 0, SEG_MS, true);
            } else {
                path.moveTo(a.x, a.y);
                if (a.x != t.x || a.y != t.y) path.lineTo(t.x, t.y);
                sd = a.stroke.continueStroke(path, 0, SEG_MS, true);
            }
            gb.addStroke(sd);
            count++;
            next.put(id, new Active(sd, t.x, t.y));
        }

        // anything that was held but is not wanted any more gets released
        for (Map.Entry<String, Active> e : active.entrySet()) {
            if (next.containsKey(e.getKey())) continue;
            if (count >= 10) break;
            Active a = e.getValue();
            Path path = new Path();
            path.moveTo(a.x, a.y);
            gb.addStroke(a.stroke.continueStroke(path, 0, 10, false));
            count++;
        }

        if (count == 0) {
            active.clear();
            return;
        }

        inFlight = true;
        active = next;
        boolean ok = dispatchGesture(gb.build(), new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription gestureDescription) {
                inFlight = false;
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!inFlight) step();
                    }
                });
            }

            @Override
            public void onCancelled(GestureDescription gestureDescription) {
                inFlight = false;
                active.clear();
            }
        }, handler);
        if (!ok) {
            inFlight = false;
            active.clear();
        }
    }

    // ------------------------------------------------------------------ layout editor overlay

    /** Shows draggable markers on top of whatever app is open so you can line them up with its controls. */
    void showEditor() {
        if (editor != null) return;
        editing = true;
        active.clear();
        inFlight = false;
        spots = ControlLayout.load(this);
        editor = new EditorView();
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        ((WindowManager) getSystemService(WINDOW_SERVICE)).addView(editor, lp);
    }

    void hideEditor() {
        if (editor != null) {
            try {
                ((WindowManager) getSystemService(WINDOW_SERVICE)).removeView(editor);
            } catch (RuntimeException ignored) {
                // already removed
            }
            editor = null;
        }
        editing = false;
    }

    private final class EditorView extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float dp;
        private final RectF[] bar = new RectF[5];
        private ControlLayout.Spot drag;
        private ControlLayout.Spot selected;
        private final int[] loc = new int[2];

        EditorView() {
            super(ControlService.this);
            dp = getResources().getDisplayMetrics().density;
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(2f * dp);
            text.setTextAlign(Paint.Align.CENTER);
            text.setFakeBoldText(true);
            for (int i = 0; i < bar.length; i++) bar[i] = new RectF();
        }

        private String barLabel(int i) {
            switch (i) {
                case 0: return "SAVE";
                case 1: return "RESET";
                case 2: return rightStick().swipe ? "CAMERA: SWIPE" : "CAMERA: STICK";
                case 3: return "SIZE -";
                default: return "SIZE +";
            }
        }

        private ControlLayout.Spot rightStick() {
            for (ControlLayout.Spot s : spots) if (s.id.equals("RS")) return s;
            return spots.get(0);
        }

        private float screenW() {
            DisplayMetrics dm = new DisplayMetrics();
            ((WindowManager) getContext().getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(dm);
            return dm.widthPixels;
        }

        private float screenH() {
            DisplayMetrics dm = new DisplayMetrics();
            ((WindowManager) getContext().getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(dm);
            return dm.heightPixels;
        }

        private float radiusOf(ControlLayout.Spot s) {
            return s.stick ? s.r * Math.min(screenW(), screenH()) : 26f * dp;
        }

        @Override
        protected void onDraw(Canvas c) {
            getLocationOnScreen(loc);
            float w = screenW(), h = screenH();
            c.drawColor(0x88000000);

            for (ControlLayout.Spot s : spots) {
                float x = s.x * w - loc[0], y = s.y * h - loc[1];
                float r = radiusOf(s);
                boolean sel = s == selected;
                fill.setColor(s.stick ? 0x553DDC84 : 0x88FFBE3C);
                c.drawCircle(x, y, r, fill);
                line.setColor(sel ? 0xFFFFFFFF : (s.stick ? 0xFF3DDC84 : 0xFFFFBE3C));
                c.drawCircle(x, y, r, line);
                text.setColor(0xFFFFFFFF);
                text.setTextSize((s.stick ? 14f : 12f) * dp);
                String label = s.label;
                if (s.id.equals("RS")) label = s.swipe ? "CAMERA (swipe)" : "CAMERA (stick)";
                c.drawText(label, x, y + 4f * dp, text);
            }

            // tool bar
            float bw = Math.min(110f * dp, (getWidth() - 24f * dp) / bar.length);
            float left = (getWidth() - bw * bar.length) / 2f;
            float top = 24f * dp;
            for (int i = 0; i < bar.length; i++) {
                bar[i].set(left + i * bw + 3f * dp, top, left + (i + 1) * bw - 3f * dp, top + 40f * dp);
                fill.setColor(i == 0 ? 0xFF2E9E62 : 0xFF2B3A55);
                c.drawRoundRect(bar[i], 10f * dp, 10f * dp, fill);
                text.setColor(0xFFFFFFFF);
                text.setTextSize(11f * dp);
                c.drawText(barLabel(i), bar[i].centerX(), bar[i].centerY() + 4f * dp, text);
            }
            text.setColor(0xFFFFFFFF);
            text.setTextSize(13f * dp);
            c.drawText("Drag each circle onto the matching control of your game.", getWidth() / 2f, top + 66f * dp, text);
            c.drawText("Tap a stick, then SIZE - / SIZE + to resize it. Press SAVE when done.", getWidth() / 2f, top + 86f * dp, text);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            getLocationOnScreen(loc);
            float w = screenW(), h = screenH();
            float x = e.getX(), y = e.getY();

            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    for (int i = 0; i < bar.length; i++) {
                        if (bar[i].contains(x, y)) {
                            pressBar(i);
                            invalidate();
                            return true;
                        }
                    }
                    drag = null;
                    float best = Float.MAX_VALUE;
                    for (ControlLayout.Spot s : spots) {
                        float dx = x - (s.x * w - loc[0]);
                        float dy = y - (s.y * h - loc[1]);
                        float d = (float) Math.hypot(dx, dy);
                        if (d <= radiusOf(s) + 12f * dp && d < best) {
                            best = d;
                            drag = s;
                        }
                    }
                    if (drag != null && drag.stick) selected = drag;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (drag != null) {
                        drag.x = Math.max(0.02f, Math.min(0.98f, (x + loc[0]) / w));
                        drag.y = Math.max(0.02f, Math.min(0.98f, (y + loc[1]) / h));
                        invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    drag = null;
                    return true;
                default:
                    return true;
            }
        }

        private void pressBar(int i) {
            switch (i) {
                case 0:
                    ControlLayout.save(ControlService.this, spots);
                    hideEditor();
                    break;
                case 1:
                    ControlLayout.reset(ControlService.this);
                    spots = ControlLayout.defaults();
                    selected = null;
                    break;
                case 2: {
                    ControlLayout.Spot rs = rightStick();
                    rs.swipe = !rs.swipe;
                    break;
                }
                case 3:
                case 4: {
                    ControlLayout.Spot s = selected != null ? selected : rightStick();
                    float f = i == 3 ? 0.88f : 1.14f;
                    s.r = Math.max(0.05f, Math.min(0.40f, s.r * f));
                    break;
                }
                default:
                    break;
            }
        }
    }
}
