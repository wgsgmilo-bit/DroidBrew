package com.droidbrew.app

import java.util.concurrent.TimeUnit

/**
 * Creates a virtual gamepad with the Sony DualShock 4 ids, so Android and games
 * detect it as a PlayStation controller.
 *
 * uinput needs root. Without root the stream still works, but there is no pad.
 */
class VirtualPad private constructor() {

    companion object {
        init {
            System.loadLibrary("uinput")
        }

        @Volatile
        private var created = false

        @Volatile
        private var lastMask = 0

        fun create(): Boolean {
            if (created)
                return true
            if (!runAsRoot("chmod 666 /dev/uinput"))
                return false
            created = nativeCreate()
            return created
        }

        fun update(mask: Int, lx: Int, ly: Int, rx: Int, ry: Int) {
            if (!created)
                return
            lastMask = mask
            nativeUpdate(mask, lx, ly, rx, ry)
        }

        fun close() {
            if (!created)
                return
            nativeClose()
            created = false
            lastMask = 0
        }

        private fun runAsRoot(command: String): Boolean {
            return try {
                val process = Runtime.getRuntime().exec(arrayOf("su", "-c", command))
                if (!process.waitFor(5, TimeUnit.SECONDS)) {
                    process.destroy()
                    return false
                }
                process.exitValue() == 0
            } catch (t: Throwable) {
                false
            }
        }

        @JvmStatic
        external fun nativeCreate(): Boolean

        @JvmStatic
        external fun nativeUpdate(mask: Int, lx: Int, ly: Int, rx: Int, ry: Int)

        @JvmStatic
        external fun nativeClose()
    }
}
