package com.droidbrew.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException

class StreamService : Service() {

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var streamThread: Thread? = null
    private var inputThread: Thread? = null

    @Volatile private var running = false

    private val lock = Object()
    private var frame: ByteArray? = null
    @Volatile private var frameSeq = 0

    private var padded: Bitmap? = null
    private var output: Bitmap? = null
    private var canvas: Canvas? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var lastCapture = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                status = "Stopped."
                stopSelf()
            }
            ACTION_START -> {
                startInForeground()
                val code = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                val data = resultData(intent)
                if (data == null) {
                    status = "Missing capture permission. Start again."
                    stopSelf()
                    return START_NOT_STICKY
                }
                startCapture(code, data)
            }
        }
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun resultData(intent: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= 33)
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        else
            intent.getParcelableExtra(EXTRA_RESULT_DATA)

    private fun startInForeground() {
        val channelId = "droidbrew_stream"
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(channelId, "Streaming", NotificationManager.IMPORTANCE_LOW)
            manager.createNotificationChannel(channel)
        }

        val notification = if (Build.VERSION.SDK_INT >= 26)
            Notification.Builder(this, channelId)
        else
            @Suppress("DEPRECATION") Notification.Builder(this)

        val built = notification
            .setContentTitle("DroidBrew")
            .setContentText("Waiting for the 3DS")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= 29)
            startForeground(NOTIF_ID, built, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else
            startForeground(NOTIF_ID, built)
    }

    private fun startCapture(resultCode: Int, data: Intent) {
        running = true

        val manager = getSystemService(MediaProjectionManager::class.java)
        val proj = manager.getMediaProjection(resultCode, data)
        if (proj == null) {
            status = "Screen capture was refused by Android."
            stopSelf()
            return
        }
        projection = proj

        captureThread = HandlerThread("droidbrew-capture").also { it.start() }
        val handler = Handler(captureThread!!.looper)

        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                status = "Capture stopped."
                stopSelf()
            }
        }, handler)

        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WindowManager::class.java).defaultDisplay).getRealMetrics(metrics)

        val screenW = metrics.widthPixels.coerceAtLeast(1)
        val screenH = metrics.heightPixels.coerceAtLeast(1)

        // Keep the phone aspect ratio, then letterbox into the 3DS screen.
        val vdW = OUT_W
        val vdH = ((OUT_W.toLong() * screenH / screenW).toInt() and 0xFFFE).coerceAtLeast(2)

        val rd = ImageReader.newInstance(vdW, vdH, PixelFormat.RGBA_8888, 3)
        reader = rd
        output = Bitmap.createBitmap(OUT_W, OUT_H, Bitmap.Config.ARGB_8888)
        canvas = Canvas(output!!).also { it.drawColor(Color.BLACK) }

        virtualDisplay = proj.createVirtualDisplay(
            "DroidBrew",
            vdW, vdH, metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            rd.surface, null, handler
        )

        rd.setOnImageAvailableListener({ r -> onFrame(r) }, handler)

        val hasPad = VirtualPad.create()
        status = if (hasPad)
            "Waiting for the 3DS on port $PORT_VIDEO. PlayStation pad is active."
        else
            "Waiting for the 3DS on port $PORT_VIDEO. No root, so there is no pad."

        streamThread = Thread { streamLoop() }.also { it.start() }
        inputThread = Thread { inputLoop() }.also { it.start() }
    }

    private fun onFrame(source: ImageReader) {
        if (!running)
            return

        val image = try {
            source.acquireLatestImage()
        } catch (t: Throwable) {
            null
        } ?: return

        try {
            val now = SystemClock.elapsedRealtime()
            if (now - lastCapture < 1000L / MAX_FPS)
                return
            lastCapture = now

            val plane = image.planes[0]
            if (plane.pixelStride != 4)
                return

            val rowStride = plane.rowStride
            val paddedW = rowStride / 4
            var bmp = padded
            if (bmp == null || bmp.width != paddedW || bmp.height != image.height) {
                bmp = Bitmap.createBitmap(paddedW, image.height, Bitmap.Config.ARGB_8888)
                padded = bmp
            }

            plane.buffer.rewind()
            bmp.copyPixelsFromBuffer(plane.buffer)

            val out = output ?: return
            val c = canvas ?: return
            c.drawColor(Color.BLACK)
            val scale = minOf(OUT_W.toFloat() / image.width, OUT_H.toFloat() / image.height)
            val dw = (image.width * scale).toInt().coerceAtLeast(1)
            val dh = (image.height * scale).toInt().coerceAtLeast(1)
            val left = (OUT_W - dw) / 2
            val top = (OUT_H - dh) / 2
            c.drawBitmap(bmp, Rect(0, 0, image.width, image.height), Rect(left, top, left + dw, top + dh), paint)

            val bytes = ByteArrayOutputStream(32 * 1024)
            out.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, bytes)
            publish(bytes.toByteArray())
        } catch (t: Throwable) {
            // One bad frame is not a reason to stop the stream.
        } finally {
            image.close()
        }
    }

    private fun publish(data: ByteArray) {
        synchronized(lock) {
            frame = data
            frameSeq++
            lock.notifyAll()
        }
    }

    // The 3DS is the client: it opens the video socket to this phone.
    private fun streamLoop() {
        while (running) {
            try {
                ServerSocket(PORT_VIDEO).use { server ->
                    server.soTimeout = 1000
                    while (running) {
                        val client = try {
                            server.accept()
                        } catch (t: SocketTimeoutException) {
                            continue
                        }
                        status = "3DS connected. Streaming."
                        client.use { sendFrames(it) }
                        status = "3DS disconnected. Waiting on port $PORT_VIDEO."
                    }
                }
            } catch (t: Throwable) {
                if (!running)
                    return
                status = "Cannot listen on port $PORT_VIDEO. Stop and start again."
                try {
                    Thread.sleep(1500)
                } catch (_: InterruptedException) {
                    return
                }
            }
        }
    }

    private fun sendFrames(client: Socket) {
        client.tcpNoDelay = true
        val out = DataOutputStream(client.getOutputStream())
        var sent = -1

        while (running) {
            val seqNow = frameSeq
            if (seqNow == sent) {
                synchronized(lock) {
                    if (frameSeq == sent)
                        lock.wait(500)
                }
                continue
            }

            val data = synchronized(lock) { frame } ?: continue
            sent = seqNow

            try {
                out.write(data.size and 0xFF)
                out.write((data.size ushr 8) and 0xFF)
                out.write((data.size ushr 16) and 0xFF)
                out.write((data.size ushr 24) and 0xFF)
                out.write(OUT_W and 0xFF)
                out.write((OUT_W ushr 8) and 0xFF)
                out.write(OUT_H and 0xFF)
                out.write((OUT_H ushr 8) and 0xFF)
                out.write(data, 0, data.size)
                out.flush()
            } catch (t: Throwable) {
                return
            }
        }
    }

    private fun inputLoop() {
        while (running) {
            try {
                ServerSocket(PORT_INPUT).use { server ->
                    server.soTimeout = 1000
                    while (running) {
                        val client = try {
                            server.accept()
                        } catch (t: SocketTimeoutException) {
                            continue
                        }
                        client.use { handlePad(it) }
                    }
                }
            } catch (t: Throwable) {
                if (!running)
                    return
                try {
                    Thread.sleep(1000)
                } catch (_: InterruptedException) {
                    return
                }
            }
        }
    }

    private fun handlePad(client: Socket) {
        client.tcpNoDelay = true
        val input = client.getInputStream()
        val buf = ByteArray(18)

        while (running) {
            var read = 0
            while (read < buf.size) {
                val n = input.read(buf, read, buf.size - read)
                if (n <= 0)
                    return
                read += n
            }

            val buttons = (buf[0].toInt() and 0xFF) or ((buf[1].toInt() and 0xFF) shl 8)
            VirtualPad.update(
                buttons,
                shortAt(buf, 2),
                shortAt(buf, 4),
                shortAt(buf, 6),
                shortAt(buf, 8)
            )
        }
    }

    private fun shortAt(buf: ByteArray, index: Int): Int =
        (buf[index].toInt() and 0xFF) or (buf[index + 1].toInt() shl 8)

    override fun onDestroy() {
        running = false
        synchronized(lock) { lock.notifyAll() }

        VirtualPad.close()

        try {
            reader?.setOnImageAvailableListener(null, null)
        } catch (_: Throwable) {
        }
        reader?.close()
        reader = null

        virtualDisplay?.release()
        virtualDisplay = null

        projection?.stop()
        projection = null

        captureThread?.quitSafely()
        captureThread = null

        streamThread?.interrupt()
        inputThread?.interrupt()
        streamThread = null
        inputThread = null

        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.droidbrew.app.START"
        const val ACTION_STOP = "com.droidbrew.app.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        private const val NOTIF_ID = 1
        private const val PORT_VIDEO = 5000
        private const val PORT_INPUT = 5001
        private const val OUT_W = 400
        private const val OUT_H = 240
        private const val MAX_FPS = 12
        private const val JPEG_QUALITY = 55

        @Volatile
        var status: String = "Ready."
    }
}
