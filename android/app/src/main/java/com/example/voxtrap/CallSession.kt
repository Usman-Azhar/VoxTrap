package com.example.voxtrap

import android.os.SystemClock
import androidx.compose.runtime.mutableStateOf

/**
 * Remembers the current call for the rest of the app.
 *
 * In memory only: nothing is saved, and no phone number is ever kept here.
 */
object CallSession {

    @Volatile
    var state: CallStateMonitor.State = CallStateMonitor.State.IDLE

    // Compose copy of [state], so the screen can show it. Kept in sync by update().
    val uiState = mutableStateOf(state)

    // When the call was answered (elapsedRealtime), or 0 when not answered.
    @Volatile
    var answeredAtMillis: Long = 0

    // Auto-cut test: end the next answered call N seconds after it is answered.
    // 0 means "not armed".
    @Volatile
    var autoCutAfterSeconds: Int = 0

    // Compose copy of [autoCutAfterSeconds], so the screen can show it.
    val uiAutoCut = mutableStateOf(0)

    /** Arm the auto-cut test, or disarm it with 0. */
    fun setAutoCut(seconds: Int) {
        autoCutAfterSeconds = seconds
        uiAutoCut.value = seconds
    }

    /**
     * Update the session from the monitor.
     * Logs how long the call lasted when it goes back to IDLE.
     */
    fun update(newState: CallStateMonitor.State) {
        if (newState == state) return
        state = newState
        uiState.value = newState

        when (newState) {
            CallStateMonitor.State.OFFHOOK -> {
                // Call was just answered.
                answeredAtMillis = SystemClock.elapsedRealtime()
            }

            CallStateMonitor.State.IDLE -> {
                // Only an answered call has a length; a missed call has none.
                if (answeredAtMillis != 0L) {
                    val seconds = (SystemClock.elapsedRealtime() - answeredAtMillis) / 1000
                    EventLog.add("STATE", "call length: $seconds s")
                }
                answeredAtMillis = 0

                // Remember one line about the call that just ended.
                // No transcript text and no phone number.
                val cutScore = PipelineState.cutScoreThisCall
                if (cutScore > 0) {
                    PipelineState.lastCallLine = "Last call: CUT (scam score $cutScore)"
                } else {
                    PipelineState.lastCallLine =
                        "Last call: ${PipelineState.level.name} (score ${PipelineState.score})"
                }
            }

            CallStateMonitor.State.RINGING -> Unit
        }
    }
}
