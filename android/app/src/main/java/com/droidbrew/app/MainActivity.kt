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
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var ipField: EditText
    private lateinit var statusView: TextView
    private var pendingIp: String = ""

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
            text = "Your Android screen on a 3DS. Controls go back to Android as a PlayStation pad."
            textSize = 15f
            setPadding(0, dp(6), 0, dp(20))
        })

        ipField = EditText(this).apply {
            hint = "3DS IP address"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            setText("192.168.1.100")
        }
        root.addView(ipField)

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

        statusView = TextView(this).apply {
            text = StreamService.status
            textSize = 14f
            setPadding(0, dp(16), 0, dp(16))
        }
        root.addView(statusView)

        root.addView(TextView(this).apply {
            text = "How to use:\n" +
                "1. Start the DroidBrew app on the 3DS.\n" +
                "2. Type the 3DS IP here and press Start.\n" +
                "3. Say yes to the screen capture prompt.\n" +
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
    }

    override fun onPause() {
        super.onPause()
        poll.removeCallbacks(pollTask)
    }

    private fun startStream() {
        val ip = ipField.text.toString().trim()
        if (!ip.contains(".")) {
            Toast.makeText(this, "Enter the 3DS IP address first.", Toast.LENGTH_SHORT).show()
            return
        }
        pendingIp = ip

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
            .putExtra(StreamService.EXTRA_IP, pendingIp)
            .putExtra(StreamService.EXTRA_RESULT_CODE, resultCode)
            .putExtra(StreamService.EXTRA_RESULT_DATA, data)

        if (Build.VERSION.SDK_INT >= 26)
            startForegroundService(intent)
        else
            startService(intent)
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private companion object {
        const val REQ_CAPTURE = 10
    }
}
