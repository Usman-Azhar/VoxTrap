package com.example.voxtrap

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * In-memory event log shown on the test screen.
 *
 * This is only for debugging during development. Nothing is ever written to a
 * file, and no audio or transcript text may be added here.
 */
object EventLog {

    // Compose state list, so the screen updates by itself when a line is added.
    val lines = mutableStateListOf<String>()

    // Keep the list small so a long demo cannot grow memory without a limit.
    private const val MAX_LINES = 300

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Add one line to the log. Safe to call from any thread.
     * The line looks like: "14:03:21.417 [SCREEN] incoming call screened (ring)".
     */
    fun add(tag: String, msg: String) {
        // A new formatter per call keeps this thread safe.
        val stamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        val text = "$stamp [$tag] $msg"

        // Same text goes to Logcat.
        Log.d("VoxTrap", text)

        // Compose state may only be changed on the main thread.
        mainHandler.post {
            lines.add(text)

            // Drop the oldest lines once we go over the limit.
            while (lines.size > MAX_LINES) {
                lines.removeAt(0)
            }
        }
    }
}
