package com.example.voxtrap

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat

/**
 * Watches the phone call state: RINGING -> OFFHOOK (answered) -> IDLE (ended).
 *
 * Android 12+ uses TelephonyCallback. Android 11 and below use the old
 * PhoneStateListener. The phone number is never read, stored or logged.
 */
class CallStateMonitor(
    private val context: Context,
    private val onState: (State) -> Unit
) {

    enum class State { RINGING, OFFHOOK, IDLE }

    private val telephonyManager =
        context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager

    // Last state we reported, so we only call onState when something really changed.
    private var lastState: State? = null

    private var telephonyCallback: TelephonyCallback? = null
    private var phoneStateListener: PhoneStateListener? = null

    /** Start listening. Safe to call twice: the second call does nothing. */
    fun start() {
        // Without READ_PHONE_STATE the telephony API gives us nothing.
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            EventLog.add("STATE", "READ_PHONE_STATE missing")
            return
        }

        // Already running.
        if (telephonyCallback != null || phoneStateListener != null) return

        if (Build.VERSION.SDK_INT >= 31) {
            val callback = CallStateCallback()
            telephonyCallback = callback
            telephonyManager.registerTelephonyCallback(context.mainExecutor, callback)
        } else {
            startLegacyListener()
        }
    }

    /** Stop listening. Safe to call twice. */
    fun stop() {
        if (Build.VERSION.SDK_INT >= 31) {
            telephonyCallback?.let { telephonyManager.unregisterTelephonyCallback(it) }
            telephonyCallback = null
        } else {
            stopLegacyListener()
        }

        // So the next start() reports the current state again.
        lastState = null
    }

    // ---- Android 12+ ----

    @RequiresApi(Build.VERSION_CODES.S)
    private inner class CallStateCallback :
        TelephonyCallback(), TelephonyCallback.CallStateListener {

        override fun onCallStateChanged(state: Int) {
            handlePhoneState(state)
        }
    }

    // ---- Android 11 and below ----

    @Suppress("DEPRECATION")
    private fun startLegacyListener() {
        val listener = object : PhoneStateListener() {
            override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                // phoneNumber is deliberately ignored: never stored, never logged.
                handlePhoneState(state)
            }
        }
        phoneStateListener = listener
        telephonyManager.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
    }

    @Suppress("DEPRECATION")
    private fun stopLegacyListener() {
        phoneStateListener?.let { telephonyManager.listen(it, PhoneStateListener.LISTEN_NONE) }
        phoneStateListener = null
    }

    // ---- Shared ----

    private fun handlePhoneState(phoneState: Int) {
        val newState = when (phoneState) {
            TelephonyManager.CALL_STATE_RINGING -> State.RINGING
            TelephonyManager.CALL_STATE_OFFHOOK -> State.OFFHOOK
            else -> State.IDLE
        }

        // Ignore repeats: the phone often sends the same state several times.
        if (newState == lastState) return
        lastState = newState

        EventLog.add("STATE", "call state -> ${newState.name}")
        onState(newState)
    }
}
