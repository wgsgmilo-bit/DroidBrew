package com.milo.homebrewmirror;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class MainActivity extends Activity {

    private static final int REQ_CAPTURE = 1;
    private static final int BG = Color.parseColor("#0F1B2D");
    private static final int CARD = Color.parseColor("#17283F");
    private static final int GREEN = Color.parseColor("#3DDC84");
    private static final int AMBER = Color.parseColor("#FFBE3C");

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView ipText;
    private TextView statusText;
    private Button streamButton;
    private Button controlsButton;
    private Button layoutButton;
    private float dp;

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            update();
            handler.postDelayed(this, 700);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        dp = getResources().getDisplayMetrics().density;

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * dp);
        root.setPadding(pad, (int) (36 * dp), pad, pad);
        scroll.addView(root);

        TextView title = text("Android Homebrew Mirror", 26, Color.WHITE, true);
        root.addView(title);
        root.addView(text("See your Android screen on your 3DS and play with its buttons.", 14, Color.parseColor("#9FB3CC"), false));

        LinearLayout card = card();
        root.addView(card, margins(0, 20, 0, 0));
        card.addView(text("Type this on your 3DS", 13, Color.parseColor("#9FB3CC"), false));
        ipText = text("...", 30, GREEN, true);
        card.addView(ipText);
        statusText = text("", 14, Color.WHITE, false);
        card.addView(statusText, margins(0, 8, 0, 0));

        streamButton = button("1. Start streaming", GREEN);
        streamButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleStreaming();
            }
        });
        root.addView(streamButton, margins(0, 20, 0, 0));

        controlsButton = button("2. Turn on 3DS controls", AMBER);
        controlsButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            }
        });
        root.addView(controlsButton, margins(0, 12, 0, 0));

        layoutButton = button("3. Place the controls on your game", AMBER);
        layoutButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ControlService svc = ControlService.instance;
                if (svc == null) {
                    startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                    return;
                }
                svc.showEditor();
                moveTaskToBack(true);
            }
        });
        root.addView(layoutButton, margins(0, 12, 0, 0));

        LinearLayout help = card();
        root.addView(help, margins(0, 24, 0, 0));
        help.addView(text("How it works", 16, Color.WHITE, true));
        help.addView(text(
                "1. Start streaming and allow screen capture.\n"
                        + "2. On the 3DS open Android Homebrew Mirror, type the IP above and press A. "
                        + "Both must be on the same Wi-Fi.\n"
                        + "3. Turn on the accessibility service so the 3DS buttons can tap and swipe for you "
                        + "(Settings > Accessibility > Android Homebrew Mirror).\n"
                        + "4. Open your game, then use step 3 to drag the circles onto the game's on-screen "
                        + "buttons, joystick and camera area. Tap SAVE.\n\n"
                        + "On the 3DS: Circle Pad is the left stick, the C-Stick (New 3DS) is the right stick, "
                        + "and SELECT switches the bottom screen to touch controls for the camera.",
                13, Color.parseColor("#C9D6E6"), false), margins(0, 8, 0, 0));

        setContentView(scroll);

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refresh);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refresh);
        super.onPause();
    }

    private void toggleStreaming() {
        if (StreamService.running) {
            Intent i = new Intent(this, StreamService.class);
            i.setAction("stop");
            startService(i);
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    update();
                }
            }, 400);
        } else {
            MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_CAPTURE && resultCode == RESULT_OK && data != null) {
            Intent i = new Intent(this, StreamService.class);
            i.putExtra("code", resultCode);
            i.putExtra("data", data);
            startForegroundService(i);
        }
    }

    private void update() {
        List<String> ips = localIps();
        if (ips.isEmpty()) {
            ipText.setText("No Wi-Fi found");
            ipText.setTextSize(22);
        } else {
            ipText.setText(ips.get(0));
            ipText.setTextSize(30);
        }

        boolean streaming = StreamService.running;
        boolean connected = StreamService.clientConnected;
        boolean controls = ControlService.instance != null;

        StringBuilder sb = new StringBuilder();
        if (ips.size() > 1) {
            sb.append("Other addresses: ");
            for (int i = 1; i < ips.size(); i++) sb.append(i > 1 ? ", " : "").append(ips.get(i));
            sb.append("\n");
        }
        sb.append(streaming ? (connected ? "Streaming: 3DS connected" : "Streaming: waiting for your 3DS") : "Streaming: off");
        sb.append("\nControls: ").append(controls ? "on" : "off (step 2)");
        statusText.setText(sb.toString());

        streamButton.setText(streaming ? "Stop streaming" : "1. Start streaming");
        controlsButton.setText(controls ? "2. 3DS controls are on" : "2. Turn on 3DS controls");
        layoutButton.setAlpha(controls ? 1f : 0.6f);
    }

    private static List<String> localIps() {
        List<String> out = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) out.add(a.getHostAddress());
                }
            }
        } catch (Exception ignored) {
            // no network information available
        }
        return out;
    }

    // ------------------------------------------------------------------ small UI helpers

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private LinearLayout card() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        int p = (int) (16 * dp);
        l.setPadding(p, p, p, p);
        GradientDrawable g = new GradientDrawable();
        g.setColor(CARD);
        g.setCornerRadius(16 * dp);
        l.setBackground(g);
        return l;
    }

    private Button button(String label, int color) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTextColor(Color.parseColor("#0F1B2D"));
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(14 * dp);
        b.setBackground(g);
        return b;
    }

    private LinearLayout.LayoutParams margins(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins((int) (l * dp), (int) (t * dp), (int) (r * dp), (int) (b * dp));
        return lp;
    }
}
