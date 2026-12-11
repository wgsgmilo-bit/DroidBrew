package com.milo.homebrewmirror;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Captures the phone screen, shrinks it to the 3DS top screen size (400x240), compresses it as
 * JPEG and sends it to the 3DS over TCP. It also reads the 3DS controls coming back.
 *
 * Wire format
 *   phone -> 3DS : u32 magic 0x4D4D4841, u32 length, JPEG bytes   (little endian)
 *   3DS -> phone : 16 byte packets, see PadState.parse
 */
public class StreamService extends Service {

    static final int PORT = 5555;
    static final int OUT_W = 400;
    static final int OUT_H = 240;
    private static final int JPEG_QUALITY = 60;
    private static final int MAGIC = 0x4D4D4841;
    private static final String CHANNEL = "stream";

    static volatile boolean running;
    static volatile boolean clientConnected;

    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private HandlerThread captureThread;
    private Handler captureHandler;
    private DisplayManager displayManager;

    private ServerSocket server;
    private volatile Socket client;
    private Thread acceptThread;
    private Thread senderThread;

    private final Object sendLock = new Object();
    private byte[] pending;     // newest frame waiting to be sent
    private byte[] lastJpeg;    // newest frame ever, re-sent to a client that just connected

    private int capW, capH, dpi;
    private Bitmap srcBmp;
    private Bitmap outBmp;
    private Canvas outCanvas;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final ByteArrayOutputStream jpegBuf = new ByteArrayOutputStream(64 * 1024);
    private long lastFrameMs;
    private boolean stopping;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "stop".equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (running || intent == null) return START_NOT_STICKY;

        int code = intent.getIntExtra("code", 0);
        Intent data = intent.getParcelableExtra("data");
        startAsForeground();

        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        projection = mpm.getMediaProjection(code, data);
        if (projection == null) {
            stopSelf();
            return START_NOT_STICKY;
        }

        captureThread = new HandlerThread("ahm-capture");
        captureThread.start();
        captureHandler = new Handler(captureThread.getLooper());

        projection.registerCallback(new MediaProjection.Callback() {
            @Override
            public void onStop() {
                stopSelf();
            }
        }, captureHandler);

        outBmp = Bitmap.createBitmap(OUT_W, OUT_H, Bitmap.Config.ARGB_8888);
        outCanvas = new Canvas(outBmp);
        running = true;
        startCapture();
        startNetwork();
        return START_NOT_STICKY;
    }

    private void startAsForeground() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Streaming", NotificationManager.IMPORTANCE_LOW));
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL)
                .setContentTitle("Android Homebrew Mirror")
                .setContentText("Streaming to your 3DS on port " + PORT)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(1, n);
        }
    }

    // ------------------------------------------------------------------ screen capture

    private void computeCaptureSize() {
        DisplayMetrics dm = new DisplayMetrics();
        ((WindowManager) getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(dm);
        dpi = dm.densityDpi;
        float sc = Math.min((float) OUT_W / dm.widthPixels, (float) OUT_H / dm.heightPixels);
        if (sc > 1f) sc = 1f;
        capW = Math.max(2, Math.round(dm.widthPixels * sc) & ~1);
        capH = Math.max(2, Math.round(dm.heightPixels * sc) & ~1);
    }

    private void startCapture() {
        computeCaptureSize();
        reader = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2);
        reader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
            @Override
            public void onImageAvailable(ImageReader r) {
                onImage(r);
            }
        }, captureHandler);
        display = projection.createVirtualDisplay("AndroidHomebrewMirror", capW, capH, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, captureHandler);

        displayManager = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        displayManager.registerDisplayListener(displayListener, captureHandler);
    }

    /** Rotating the phone changes the screen size, so the capture has to be rebuilt. */
    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override
        public void onDisplayAdded(int displayId) {
        }

        @Override
        public void onDisplayRemoved(int displayId) {
        }

        @Override
        public void onDisplayChanged(int displayId) {
            if (!running || display == null) return;
            int oldW = capW, oldH = capH;
            computeCaptureSize();
            if (oldW == capW && oldH == capH) return;
            ImageReader old = reader;
            reader = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2);
            reader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
                @Override
                public void onImageAvailable(ImageReader r) {
                    onImage(r);
                }
            }, captureHandler);
            display.setSurface(reader.getSurface());
            display.resize(capW, capH, dpi);
            if (old != null) old.close();
        }
    };

    private void onImage(ImageReader r) {
        Image img = null;
        try {
            img = r.acquireLatestImage();
            if (img == null) return;
            long now = SystemClock.uptimeMillis();
            // about 30 fps while a 3DS is connected, one frame a second otherwise
            long minGap = clientConnected ? 30 : 1000;
            if (now - lastFrameMs < minGap) return;
            lastFrameMs = now;

            Image.Plane plane = img.getPlanes()[0];
            ByteBuffer buf = plane.getBuffer();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            int w = img.getWidth(), h = img.getHeight();
            int bmpW = rowStride / pixelStride;
            if (srcBmp == null || srcBmp.getWidth() != bmpW || srcBmp.getHeight() != h) {
                srcBmp = Bitmap.createBitmap(bmpW, h, Bitmap.Config.ARGB_8888);
            }
            buf.rewind();
            srcBmp.copyPixelsFromBuffer(buf);

            // fit the picture inside 400x240 with black bars
            float sc = Math.min((float) OUT_W / w, (float) OUT_H / h);
            int dw = Math.round(w * sc), dh = Math.round(h * sc);
            int dx = (OUT_W - dw) / 2, dy = (OUT_H - dh) / 2;
            outCanvas.drawColor(Color.BLACK);
            outCanvas.drawBitmap(srcBmp, new Rect(0, 0, w, h), new Rect(dx, dy, dx + dw, dy + dh), paint);

            jpegBuf.reset();
            outBmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, jpegBuf);
            byte[] jpg = jpegBuf.toByteArray();
            synchronized (sendLock) {
                lastJpeg = jpg;
                if (clientConnected) {
                    pending = jpg;
                    sendLock.notifyAll();
                }
            }
        } catch (RuntimeException ignored) {
            // a frame that fails to convert is simply skipped
        } finally {
            if (img != null) img.close();
        }
    }

    // ------------------------------------------------------------------ network

    private void startNetwork() {
        acceptThread = new Thread(new Runnable() {
            @Override
            public void run() {
                acceptLoop();
            }
        }, "ahm-accept");
        acceptThread.start();

        senderThread = new Thread(new Runnable() {
            @Override
            public void run() {
                sendLoop();
            }
        }, "ahm-send");
        senderThread.start();
    }

    private void acceptLoop() {
        try {
            server = new ServerSocket();
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress(PORT));
            while (running) {
                final Socket s = server.accept();
                s.setTcpNoDelay(true);
                s.setSoTimeout(3000);
                closeClient();
                synchronized (sendLock) {
                    client = s;
                    clientConnected = true;
                    pending = lastJpeg; // show something right away
                    sendLock.notifyAll();
                }
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        readLoop(s);
                    }
                }, "ahm-read").start();
            }
        } catch (IOException ignored) {
            // server closed or port busy
        }
    }

    private void readLoop(Socket s) {
        byte[] b = new byte[16];
        try {
            DataInputStream in = new DataInputStream(s.getInputStream());
            while (running && s == client) {
                in.readFully(b);
                PadState p = PadState.parse(b);
                if (p == null) break;
                ControlService svc = ControlService.instance;
                if (svc != null) svc.setPad(p);
            }
        } catch (IOException ignored) {
            // 3DS left or went quiet
        } finally {
            ControlService svc = ControlService.instance;
            if (svc != null) svc.setPad(PadState.NEUTRAL);
            synchronized (sendLock) {
                if (client == s) {
                    client = null;
                    clientConnected = false;
                }
            }
            try {
                s.close();
            } catch (IOException ignored) {
                // already closed
            }
        }
    }

    private void sendLoop() {
        ByteBuffer header = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
        while (running) {
            byte[] data;
            synchronized (sendLock) {
                while (running && pending == null) {
                    try {
                        sendLock.wait(500);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                data = pending;
                pending = null;
            }
            Socket s = client;
            if (data == null || s == null) continue;
            try {
                header.clear();
                header.putInt(MAGIC);
                header.putInt(data.length);
                OutputStream out = s.getOutputStream();
                out.write(header.array(), 0, 8);
                out.write(data);
                out.flush();
            } catch (IOException e) {
                closeClient();
            }
        }
    }

    private void closeClient() {
        Socket s;
        synchronized (sendLock) {
            s = client;
            client = null;
            clientConnected = false;
        }
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
                // already closed
            }
        }
    }

    // ------------------------------------------------------------------ shutdown

    @Override
    public void onDestroy() {
        if (stopping) {
            super.onDestroy();
            return;
        }
        stopping = true;
        running = false;
        clientConnected = false;
        closeClient();
        try {
            if (server != null) server.close();
        } catch (IOException ignored) {
            // already closed
        }
        synchronized (sendLock) {
            sendLock.notifyAll();
        }
        if (displayManager != null) displayManager.unregisterDisplayListener(displayListener);
        if (display != null) display.release();
        if (reader != null) reader.close();
        if (projection != null) projection.stop();
        if (captureThread != null) captureThread.quitSafely();
        ControlService svc = ControlService.instance;
        if (svc != null) svc.setPad(PadState.NEUTRAL);
        super.onDestroy();
    }
}
