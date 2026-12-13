package com.example.voxtrap

import android.content.Context

/**
 * What the rules think about a call.
 * The rules engine is not built yet, so nothing calls this so far.
 */
enum class Verdict { SAFE, SUSPICIOUS, SCAM }

/** How the rules report a result to the rest of the app. */
fun interface VerdictListener {
    fun onVerdict(v: Verdict, score: Int)
}

/** Single place where a verdict turns into an action. */
object VerdictHandler {
    fun handle(context: Context, v: Verdict, score: Int) {
        if (v == Verdict.SCAM) {
            CallCutter.endCall(context, "scam score=$score")
        }
    }
}
