package com.droidbrew.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : Activity() {

    private lateinit var ipView: TextView
    private lateinit var statusView: TextView

    private val poll = Handler(Looper.getMainLooper())
    private val pollTask = object : Runnable {
        override fun run() {
            statusView.text = StreamService.status
            poll.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(30), dp(22), dp(22))
        }

        root.addView(TextView(this).apply {
            text = "DroidBrew"
            textSize = 32f
            setTextColor(0xFF111111.toInt())
        })
        root.addView(TextView(this).apply {
            text = "Type the phone address below on the 3DS. The 3DS connects to the phone."
            textSize = 15f
            setPadding(0, dp(6), 0, dp(18))
        })

        ipView = TextView(this).apply {
            text = "Phone IP: ${phoneIp()}"
            textSize = 24f
            setTextColor(0xFF0B57D0.toInt())
            setPadding(0, 0, 0, dp(10))
        }
        root.addView(ipView)

        root.addView(Button(this).apply {
            text = "Start streaming"
            setOnClickListener { startStream() }
        })
        root.addView(Button(this).apply {
            text = "Stop"
            setOnClickListener {
                startService(Intent(this@MainActivity, StreamService::class.java)
                    .setAction(StreamService.ACTION_STOP))
            }
        })
        root.addView(Button(this).apply {
            text = "Refresh the IP"
            setOnClickListener { ipView.text = "Phone IP: ${phoneIp()}" }
        })

        statusView = TextView(this).apply {
            text = StreamService.status
            textSize = 14f
            setPadding(0, dp(16), 0, dp(16))
        }
        root.addView(statusView)

        root.addView(TextView(this).apply {
            text = "How to use:\n" +
                "1. Press Start streaming here and allow screen capture.\n" +
                "2. On the 3DS, press SELECT and type the phone IP.\n" +
                "3. The picture starts when the 3DS connects.\n" +
                "4. On the 3DS, tap MODE for touch camera, or use the C-stick.\n\n" +
                "The PlayStation pad needs root, so the app can open /dev/uinput."
            textSize = 13f
        })

        setContentView(root)

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 40)
        }
    }

    override fun onResume() {
        super.onResume()
        poll.post(pollTask)
        ipView.text = "Phone IP: ${phoneIp()}"
    }

    override fun onPause() {
        super.onPause()
        poll.removeCallbacks(pollTask)
    }

    private fun startStream() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        startActivityForResult(manager.createScreenCaptureIntent(), REQ_CAPTURE)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_CAPTURE)
            return
        if (resultCode != RESULT_OK || data == null) {
            statusView.text = "Screen capture was not allowed."
            return
        }

        val intent = Intent(this, StreamService::class.java)
            .setAction(StreamService.ACTION_START)
            .putExtra(StreamService.EXTRA_RESULT_CODE, resultCode)
            .putExtra(StreamService.EXTRA_RESULT_DATA, data)

        if (Build.VERSION.SDK_INT >= 26)
            startForegroundService(intent)
        else
            startService(intent)
    }

    private fun phoneIp(): String {
        var fallback: String? = null
        try {
            // Wi-Fi first: a phone can also be up on mobile data or VPN, and
            // the 3DS can only reach the address of the local Wi-Fi network.
            for (nif in NetworkInterface.getNetworkInterfaces()) {
                if (!nif.isUp || nif.isLoopback)
                    continue
                for (address in nif.inetAddresses) {
                    if (address !is Inet4Address || address.isLoopbackAddress)
                        continue
                    val text = address.hostAddress ?: continue
                    if (nif.name == "wlan0" || nif.name.startsWith("wlan"))
                        return text
                    if (fallback == null)
                        fallback = text
                }
            }
        } catch (t: Throwable) {
            // Fall though to the message below.
        }
        return fallback ?: "not on Wi-Fi"
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private companion object {
        const val REQ_CAPTURE = 10
    }
}
