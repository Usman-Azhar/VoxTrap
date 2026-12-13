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

    // "Listening" / "Idle" / "Accessibility OFF" / "Model missing"
    var status by mutableStateOf("Idle")

    // Default OFF. Memory only, never saved.
    var autoCut by mutableStateOf(false)
}