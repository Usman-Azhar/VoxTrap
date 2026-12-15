package com.example.voxtrap

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * What the screen shows about the current call. Memory only.
 * Change these from the main thread (LivePipeline does that for you).
 */
object PipelineState {
    var score by mutableIntStateOf(0)
    var level by mutableStateOf(Verdict.SAFE)
    var conceptLabels by mutableStateOf<List<String>>(emptyList())

    // "Protected" / "Setup needed" / "Model missing" / "Call in progress" / "Listening to call"
    var status by mutableStateOf("Idle")

    // Default ON. Saved as one yes/no in ProtectionSettings; loaded at service start.
    var autoCut by mutableStateOf(true)

    // One-line summary of the last finished call, in memory only.
    // Holds a level and score only: never transcript text or a phone number.
    var lastCallLine by mutableStateOf("Last call: none yet")

    // Score of the cut made during the current call, or 0 when it was not cut.
    @Volatile
    var cutScoreThisCall: Int = 0
}