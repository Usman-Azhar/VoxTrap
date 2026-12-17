package com.example.voxtrap

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat

/**
 * Foreground service that records from the microphone and writes numbers
 * (RMS and peak) to the on-screen log, so we can see on a real phone whether
 * Android silences the microphone during a call.
 *
 * The recording itself lives in [GateRecorder], which is shared with the
 * accessibility debug service. This class only owns the foreground notification,
 * the call tracking and the auto-cut test.
 *
 * Audio is never saved. The last 10 seconds live in a short array in memory,
 * and that array is wiped to zeros when recording stops.
 */
class MicGateService : Service() {

    // The recorder for this service run, tag "MIC" keeps the old log lines.
    private var recorder: GateRecorder? = null

    private var monitor: CallStateMonitor? = null

    // Default audio source that worked on the test phone (speaker on, in call).
    private var sourceName = SOURCE_VOICE_RECOGNITION
    private var recordMode = MODE_AT_ANSWER

    // Checks the auto-cut test twice a second while the service runs.
    private val handler = Handler(Looper.getMainLooper())

    // Answered time we already fired the auto-cut for, so it fires once per call.
    private var autoCutFiredForAnsweredAt = -1L

    private val autoCutCheck = object : Runnable {
        override fun run() {
            checkAutoCut()
            handler.postDelayed(this, 500)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        sourceName = intent?.getStringExtra(EXTRA_SOURCE) ?: SOURCE_VOICE_RECOGNITION
        recordMode = intent?.getStringExtra(EXTRA_MODE) ?: MODE_AT_ANSWER

        // Must happen quickly after startForegroundService().
        startAsForeground()

        // Without the microphone permission there is nothing to measure.
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            EventLog.add("MIC", "RECORD_AUDIO missing - stopping")
            stopSelf()
            return START_NOT_STICKY
        }

        // Fresh start: drop any old recording and counters.
        recorder?.stop()
        recorder = null

        lastVerdict.value = "none yet"
        serviceRunning.value = true

        // The recorder owns the reading loop for both modes.
        val newRecorder = GateRecorder(this, sourceName, recordMode, "MIC")
        recorder = newRecorder

        // The service owns call monitoring while it runs.
        monitor?.stop()
        monitor = CallStateMonitor(this) { state ->
            CallSession.update(state)
            // Same model handling and diagnostics as the accessibility service.
            ModelKeeper.onCallState(applicationContext, state)
            newRecorder.onCallState(state)
        }
        monitor?.start()

        // Auto-cut test runs while protection is ON, even if audio is silenced.
        autoCutFiredForAnsweredAt = -1L
        handler.removeCallbacks(autoCutCheck)
        handler.postDelayed(autoCutCheck, 500)

        // ALWAYS starts now; AT_ANSWER waits for the call to be answered.
        newRecorder.start()

        EventLog.add("MIC", "service started src=$sourceName mode=$recordMode")
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        recorder?.stop()
        recorder = null
        monitor?.stop()
        monitor = null
        serviceRunning.value = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        EventLog.add("MIC", "service stopped")
        super.onDestroy()
    }

    /**
     * Test trigger for "the rules found a scam".
     * If the user armed an auto-cut, end the answered call once it has lasted
     * at least the armed number of seconds. Fires once per call.
     */
    private fun checkAutoCut() {
        val armedSeconds = CallSession.autoCutAfterSeconds
        if (armedSeconds <= 0) return
        if (CallSession.state != CallStateMonitor.State.OFFHOOK) return

        val answeredAt = CallSession.answeredAtMillis
        if (answeredAt == 0L) return
        if (answeredAt == autoCutFiredForAnsweredAt) return

        val elapsedSeconds = (SystemClock.elapsedRealtime() - answeredAt) / 1000
        if (elapsedSeconds < armedSeconds) return

        // Remember this call and disarm, so it cannot fire twice.
        autoCutFiredForAnsweredAt = answeredAt
        CallSession.setAutoCut(0)

        EventLog.add("CUT", "auto-cut fired after $elapsedSeconds s (armed $armedSeconds s)")
        CallCutter.endCall(applicationContext, "auto-cut test")
    }

    // ---- Foreground notification ----

    private fun startAsForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "VoxTrap mic gate",
            NotificationManager.IMPORTANCE_LOW
        )
        manager.createNotificationChannel(channel)

        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("VoxTrap protection is ON (test)")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()

        startForeground(
            NOTIF_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        )
    }

    companion object {
        const val EXTRA_SOURCE = "source"
        const val EXTRA_MODE = "mode"

        // Same names as before; the values now live in GateRecorder.
        const val SOURCE_MIC = GateRecorder.SOURCE_MIC
        const val SOURCE_VOICE_RECOGNITION = GateRecorder.SOURCE_VOICE_RECOGNITION
        const val SOURCE_UNPROCESSED = GateRecorder.SOURCE_UNPROCESSED
        const val SOURCE_VOICE_COMMUNICATION = GateRecorder.SOURCE_VOICE_COMMUNICATION

        const val MODE_AT_ANSWER = GateRecorder.MODE_AT_ANSWER
        const val MODE_ALWAYS = GateRecorder.MODE_ALWAYS

        private const val CHANNEL_ID = "voxtrap_gate"
        private const val NOTIF_ID = 42

        /** Last gate verdict, shown on the test screen. */
        val lastVerdict = GateRecorder.lastVerdict

        /** True while the service runs, so the screen will not start a second monitor. */
        val serviceRunning = mutableStateOf(false)
    }
}
