package com.example.voxtrap

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.pm.PackageManager
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat

/**
 * PART OF THE PRODUCT FLOW.
 *
 * Android silences a normal app's microphone during a call. With audio source
 * VOICE_RECOGNITION the call audio can be heard on speakerphone only while
 * this service is enabled in Settings. Without it, capture stops.
 *
 * It never reads the screen: onAccessibilityEvent and onInterrupt are empty,
 * and no event or window content is stored or logged. The accessibility
 * permission is used only to get call audio.
 */
class VoxAccessibilityService : AccessibilityService() {

    private var monitor: CallStateMonitor? = null
    private var recorder: GateRecorder? = null
    private var connected = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        connected = true
        EventLog.add("ACC", "accessibility service connected")

        ProtectionSettings.load(this)
        autoStart()
    }

    /** Starts protection by itself: no button, no screen. Never starts twice. */
    private fun autoStart() {
        if (recorder != null) return

        val missing = when {
            !isGranted(Manifest.permission.RECORD_AUDIO) -> "RECORD_AUDIO"
            !isGranted(Manifest.permission.READ_PHONE_STATE) -> "READ_PHONE_STATE"
            else -> null
        }
        if (missing != null) {
            EventLog.add("ACC", "ACC auto-start skipped: $missing missing")
            LivePipeline.setStatus("Setup needed")
            return
        }

        startGate(GateRecorder.SOURCE_VOICE_RECOGNITION, GateRecorder.MODE_AT_ANSWER)
        ModelKeeper.refreshStatus(this)
    }

    private fun isGranted(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(this, permission) ==
            PackageManager.PERMISSION_GRANTED
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Empty on purpose. We never look at screen content.
    }

    override fun onInterrupt() {
        // Empty on purpose.
    }

    override fun onUnbind(intent: Intent?): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    /** Start recording in this service, following the call state. */
    fun startGate(source: String, mode: String) {
        stopGate()

        val newRecorder = GateRecorder(this, source, mode, "ACC")
        recorder = newRecorder

        // Same call tracking as the foreground service.
        monitor = CallStateMonitor(this) { state ->
            CallSession.update(state)
            ModelKeeper.onCallState(applicationContext, state)
            newRecorder.onCallState(state)
        }
        monitor?.start()

        // ALWAYS starts now; AT_ANSWER waits for the call to be answered.
        newRecorder.start()

        EventLog.add("ACC", "gate started src=$source mode=$mode")
    }

    /** Stop recording and call tracking. Safe to call twice. */
    fun stopGate() {
        val hadGate = recorder != null || monitor != null

        recorder?.stop()
        recorder = null
        monitor?.stop()
        monitor = null

        if (hadGate) {
            EventLog.add("ACC", "gate stopped")
        }
    }

    /**
     * A copy of the newest [seconds] seconds of call audio from this service's
     * recorder (tag "ACC"), oldest sample first. This is the recorder that
     * works during a call. Empty when the gate is not running or nothing was
     * recorded yet. Memory only; nothing is stored.
     */
    fun snapshotAudio(seconds: Int): ShortArray {
        val current = recorder ?: return ShortArray(0)
        return current.snapshot(seconds)
    }

    private fun disconnect() {
        if (!connected) return
        connected = false

        if (instance === this) {
            instance = null
        }
        stopGate()
        ModelKeeper.onServiceStop()
        EventLog.add("ACC", "accessibility service disconnected")
    }

    companion object {
        /** Set while the system has the service enabled and bound. */
        @Volatile
        var instance: VoxAccessibilityService? = null
            private set
    }
}
