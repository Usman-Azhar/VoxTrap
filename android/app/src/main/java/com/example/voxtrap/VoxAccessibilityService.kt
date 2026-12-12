package com.example.voxtrap

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

/**
 * DEBUG EXPERIMENT ONLY.
 *
 * Android silences the normal microphone during a call. This service checks
 * whether an accessibility service can still hear audio on speakerphone.
 *
 * It never reads the screen: onAccessibilityEvent and onInterrupt are empty,
 * and no event or window content is stored or logged.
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

    private fun disconnect() {
        if (!connected) return
        connected = false

        if (instance === this) {
            instance = null
        }
        stopGate()
        EventLog.add("ACC", "accessibility service disconnected")
    }

    companion object {
        /** Set while the system has the service enabled and bound. */
        @Volatile
        var instance: VoxAccessibilityService? = null
            private set
    }
}
