package com.example.voxtrap

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Debug-only panel for speech to text (chunks 8a and 8b).
 *
 * It loads a model from the app's external files folder and transcribes the
 * last 10 seconds of audio from the accessibility recorder (tag "ACC"), which
 * is the one that works during a call.
 *
 * Everything is in memory: the audio comes from the recorder's ring buffer and
 * the text is only logged. This panel is built into the app only when the
 * build is debuggable, which is why the transcript may be shown here.
 */
@Composable
fun WhisperDebugPanel(context: Context) {
    var modelFile by remember { mutableStateOf("ggml-small-q5_1.bin") }
    var threadsText by remember { mutableStateOf(PipelineConfig.threads.toString()) }
    var audioCtxText by remember { mutableStateOf(PipelineConfig.audioCtx.toString()) }
    var language by remember { mutableStateOf("ur") }
    var prompt by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    // Compose state must be changed on the main thread, so background work
    // reports back through this handler (same rule as EventLog).
    val main = remember { Handler(Looper.getMainLooper()) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Spacer(Modifier.height(16.dp))

        Text(
            text = "Whisper (debug)",
            style = MaterialTheme.typography.titleSmall
        )

        Spacer(Modifier.height(8.dp))

        OutlinedTextField(
            value = modelFile,
            onValueChange = { modelFile = it },
            label = { Text("Model file") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = threadsText,
            onValueChange = {
                threadsText = it
                val n = it.trim().toIntOrNull()
                if (n != null && n > 0) PipelineConfig.threads = n
            },
            label = { Text("Threads") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = audioCtxText,
            onValueChange = {
                audioCtxText = it
                val n = it.trim().toIntOrNull()
                if (n != null && n >= 0) PipelineConfig.audioCtx = n
            },
            label = { Text("audio_ctx") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = language,
            onValueChange = { language = it },
            label = { Text("Language") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = prompt,
            onValueChange = { prompt = it },
            label = { Text("Prompt") },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(8.dp))

        Button(
            onClick = {
                val engine = WhisperEngine.instance(context)
                val name = modelFile.trim()
                busy = true
                // Loading a model reads tens of MB, so keep the UI responsive.
                Thread {
                    try {
                        if (engine.load(name)) {
                            EventLog.add("STT", "system info: ${WhisperLib.systemInfo()}")
                        }
                    } finally {
                        main.post { busy = false }
                    }
                }.start()
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Load model")
        }

        Spacer(Modifier.height(8.dp))

        Button(
            onClick = {
                val service = VoxAccessibilityService.instance
                if (service == null) {
                    EventLog.add("STT", "start protection first")
                    return@Button
                }

                val pcm = service.snapshotAudio(10)
                if (pcm.isEmpty()) {
                    EventLog.add("STT", "no audio yet - start protection first")
                    return@Button
                }

                // Numbers first: a silent snapshot means the audio is the
                // problem, not whisper.
                val seconds = pcm.size / 16000.0
                var sum = 0.0
                var peakAbs = 0
                for (sample in pcm) {
                    val d = sample / 32768.0
                    sum += d * d
                    if (abs(sample.toInt()) > peakAbs) peakAbs = abs(sample.toInt())
                }
                val rms = sqrt(sum / pcm.size)
                val peak = peakAbs / 32768.0
                EventLog.add(
                    "STT",
                    String.format(
                        Locale.US,
                        "snapshot %.1f s rms=%.4f peak=%.3f",
                        seconds,
                        rms,
                        peak
                    )
                )

                val threadCount = max(1, PipelineConfig.threads)
                val lang = language.trim().ifEmpty { "ur" }
                val initialPrompt = prompt
                val audioCtx = PipelineConfig.audioCtx

                busy = true
                Thread {
                    try {
                        val result = WhisperEngine.instance(context)
                            .transcribe(pcm, lang, threadCount, initialPrompt, audioCtx)
                        val sttSeconds = result.millis / 1000.0
                        val rtf = if (seconds > 0) sttSeconds / seconds else 0.0
                        val text = if (result.text.isBlank()) "(no text)" else result.text.trim()
                        EventLog.add(
                            "STT",
                            String.format(
                                Locale.US,
                                "STT %.1f s for %.1f s audio (RTF %.2f): %s",
                                sttSeconds,
                                seconds,
                                rtf,
                                text
                            )
                        )
                    } finally {
                        main.post { busy = false }
                    }
                }.start()
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Transcribe last 10 s")
        }

        Spacer(Modifier.height(8.dp))

        Button(
            onClick = {
                val loaded = WhisperLib.available
                val info = if (loaded) {
                    try {
                        WhisperLib.systemInfo()
                    } catch (t: Throwable) {
                        "error: ${t.javaClass.simpleName}"
                    }
                } else {
                    "not loaded"
                }
                EventLog.add("WHISPER", "lib loaded=$loaded info=$info")
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Whisper system info")
        }
    }
}
