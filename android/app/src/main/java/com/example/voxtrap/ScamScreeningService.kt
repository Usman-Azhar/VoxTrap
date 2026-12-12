package com.example.voxtrap

import android.telecom.Call
import android.telecom.CallScreeningService

/**
 * Runs while a call is ringing.
 *
 * For now it only writes one line to the on-screen log. It never logs the phone
 * number, and it always allows the call (we never reject at ring time).
 */
class ScamScreeningService : CallScreeningService() {

    override fun onScreenCall(details: Call.Details) {
        if (details.callDirection == Call.Details.DIRECTION_INCOMING) {
            EventLog.add("SCREEN", "incoming call screened (ring)")
        }

        // Empty builder = allow the call, allow audio, no rejection.
        respondToCall(details, CallResponse.Builder().build())
    }
}
