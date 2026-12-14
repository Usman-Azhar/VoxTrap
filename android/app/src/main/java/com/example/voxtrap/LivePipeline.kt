package com.example.voxtrap

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import kotlin.math.sqrt

/**
 * Call audio -> speech to text -> rules -> action. Everything in memory.
 *
 * - GateRecorder calls onAudio() for every 0.5 s block.
 * - Blocks become 6 s chunks (1 s overlap). One worker thread transcribes them.
 * - The last 5 accepted texts (about 30 s) are scored together.
 * - Transcript text is logged only in debuggable builds.
 */
object LivePipeline {

    private const val TAG = "PIPE"
    private const val SAMPLE_RATE = 16000
    private const val CHUNK_SAMPLES = 6 * SAMPLE_RATE
    private const val OVERLAP_SAMPLES = 1 * SAMPLE_RATE
    private const val MIN_RMS = 0.006
    private const val MAX_WAITING = 2
    private const val WINDOW_CHUNKS = 5
    private const val CHANNEL_ID = "voxtrap_alerts"
    private const val NOTIF_ID = 8

    /** Model file in /sdcard/Android/data/com.example.voxtrap/files/ */
    var modelFile = "ggml-small-q5_1.bin"

    // Words that, alone, mean Whisper echoed a prompt or invented junk.
    private val ECHO_WORDS = setOf(
        "otp", "cnic", "bank", "account", "easypaisa", "jazzcash",
        "موسیقی", "music"
    )

    private class Chunk(
        val pcm: ShortArray,
        val endedAt: Long,
        val gen: Int,
        val number: Int
    )

    private val ui = Handler(Looper.getMainLooper())
    private val stateLock = Any()
    private val queue = LinkedBlockingQueue<Chunk>()

    @Volatile
    private var appContext: Context? = null

    // ---- Guarded by stateLock ----
    private val chunkBuf = ShortArray(CHUNK_SAMPLES)
    private var filled = 0
    private var generation = 0
    private var chunkCounter = 0
    private var activeSource: String? = null
    private val window = ArrayDeque<String>()
    private var cutDone = false
    private var notified = false
    private var worker: Thread? = null

    // ---- Called by the recorder thread ----

    /**
     * Collects audio while a call is answered. Only the first recorder that
     * sends audio in a call is used, so two recorders never double the audio.
     */
    fun onAudio(block: ShortArray, read: Int, context: Context, source: String) {
        if (CallSession.state != CallStateMonitor.State.OFFHOOK) return
        if (read <= 0) return
        appContext = context.applicationContext

        synchronized(stateLock) {
            val active = activeSource
            if (active == null) {
                activeSource = source
            } else if (active != source) {
                return
            }
            ensureWorker()

            var offset = 0
            while (offset < read) {
                val room = CHUNK_SAMPLES - filled
                val take = minOf(room, read - offset)
                System.arraycopy(block, offset, chunkBuf, filled, take)
                filled += take
                offset += take

                if (filled == CHUNK_SAMPLES) {
                    chunkCounter++
                    val chunk = Chunk(
                        chunkBuf.copyOf(),
                        SystemClock.elapsedRealtime(),
                        generation,
                        chunkCounter
                    )
                    // Keep the last second as the start of the next chunk.
                    System.arraycopy(
                        chunkBuf, CHUNK_SAMPLES - OVERLAP_SAMPLES,
                        chunkBuf, 0, OVERLAP_SAMPLES
                    )
                    filled = OVERLAP_SAMPLES
                    submit(chunk)
                }
            }
        }
    }

    // Called inside stateLock.
    private fun submit(chunk: Chunk) {
        if (rms(chunk.pcm) < MIN_RMS) {
            EventLog.add(TAG, "PIPE skip quiet chunk ${chunk.number}")
            return
        }
        queue.add(chunk)
        while (queue.size > MAX_WAITING) {
            queue.poll()
            EventLog.add(TAG, "PIPE backlog: dropped a chunk")
        }
    }

    // Called inside stateLock.
    private fun ensureWorker() {
        if (worker != null) return
        val t = Thread {
            while (true) {
                try {
                    val chunk = queue.take()
                    process(chunk)
                } catch (e: InterruptedException) {
                    return@Thread
                } catch (t: Throwable) {
                    EventLog.add(TAG, "PIPE worker error: ${t.javaClass.simpleName}")
                }
            }
        }
        t.isDaemon = true
        t.name = "VoxPipeline"
        worker = t
        t.start()
    }

    // ---- Worker thread ----

    private fun process(chunk: Chunk) {
        val ctx = appContext ?: return
        RuleEngine.load(ctx)

        val result = WhisperEngine.instance(ctx).transcribe(chunk.pcm, "ur", 4, "")
        val sttSeconds = result.millis / 1000.0
        val text = result.text.trim()

        if (text.isEmpty()) {
            if (result.millis == 0L) {
                // The engine returns at once when no model is loaded.
                postStatus("Model missing")
            }
            EventLog.add(TAG, "PIPE rejected: empty")
            return
        }

        val reason = rejectReason(text)
        if (reason != null) {
            EventLog.add(TAG, "PIPE rejected: $reason")
            return
        }

        val joined: String? = synchronized(stateLock) {
            if (chunk.gen != generation) {
                null // the call ended while we were transcribing
            } else {
                window.addLast(text)
                while (window.size > WINDOW_CHUNKS) window.removeFirst()
                window.joinToString(" ")
            }
        }
        if (joined == null) return

        val scored = RuleEngine.score(joined)
        val latency = (SystemClock.elapsedRealtime() - chunk.endedAt) / 1000.0
        val ids = scored.hits.joinToString(",") { it.id }.ifEmpty { "none" }

        EventLog.add(
            TAG,
            String.format(
                Locale.US,
                "PIPE chunk %d stt=%.1fs score=%d level=%s rules=%s latency=%.1fs",
                chunk.number, sttSeconds, scored.score, scored.level.name, ids, latency
            )
        )
        if (isDebuggable(ctx)) {
            EventLog.add(TAG, "PIPE text: $text")
        }

        val stillCurrent = synchronized(stateLock) { chunk.gen == generation }
        if (!stillCurrent) return

        publish(scored)
        act(ctx, scored, "live")
    }

    /** Null when the text is fine, otherwise the reason it is thrown away. */
    private fun rejectReason(text: String): String? {
        val words = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return "empty"

        if (words.size >= 8) {
            val unique = words.map { it.lowercase(Locale.ROOT) }.toSet().size
            if (unique * 100 < words.size * 30) return "repetition loop"
        }

        val tokens = RuleEngine.normalize(text).split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return "no words"
        if (tokens.all { it in ECHO_WORDS }) return "echo of keywords only"
        return null
    }

    // ---- Test without audio ----

    /** Scores a text directly (no audio, no Whisper) and runs the same actions. */
    fun submitText(context: Context, text: String) {
        val ctx = context.applicationContext
        appContext = ctx
        RuleEngine.load(ctx)

        val scored = RuleEngine.score(text)
        val ids = scored.hits.joinToString(",") { it.id }.ifEmpty { "none" }
        EventLog.add(
            TAG,
            "PIPE fake score=${scored.score} level=${scored.level.name} rules=$ids"
        )
        if (isDebuggable(ctx)) {
            EventLog.add(TAG, "PIPE text: $text")
        }

        publish(scored)
        act(ctx, scored, "fake")
    }

    // ---- Start / stop / reset ----

    /** Call when protection starts: loads the model on a background thread. */
    fun startProtection(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        postStatus("Listening")
        Thread {
            val ok = WhisperEngine.instance(ctx).load(modelFile)
            postStatus(if (ok) "Listening" else "Model missing")
        }.start()
    }

    /** Call when protection stops. */
    fun stopProtection() {
        postStatus("Idle")
        reset()
    }

    /** Clears window, queue, state and flags. Call when the call goes IDLE. */
    fun reset() {
        synchronized(stateLock) {
            generation++
            queue.clear()
            filled = 0
            chunkCounter = 0
            activeSource = null
            window.clear()
            cutDone = false
            notified = false
        }
        ui.post {
            PipelineState.score = 0
            PipelineState.level = Verdict.SAFE
            PipelineState.conceptLabels = emptyList()
        }
    }

    // ---- Actions (shared by audio and fake text) ----

    private fun act(context: Context, result: RuleResult, source: String) {
        var doCut = false
        var doNotify = false

        synchronized(stateLock) {
            val inCall = CallSession.state == CallStateMonitor.State.OFFHOOK
            if (result.level == Verdict.SCAM && inCall &&
                PipelineState.autoCut && !cutDone
            ) {
                cutDone = true
                doCut = true
            }
            if (result.level == Verdict.SUSPICIOUS && inCall && !notified) {
                notified = true
                doNotify = true
            }
        }

        if (doCut) {
            EventLog.add(TAG, "PIPE cutting call ($source), score=${result.score}")
            VerdictHandler.handle(context, Verdict.SCAM, result.score)
        }
        if (doNotify) {
            postSuspiciousNotification(context)
        }
    }

    private fun postSuspiciousNotification(context: Context) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            EventLog.add(TAG, "PIPE suspicious call (no notification permission)")
            return
        }

        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "VoxTrap alerts", NotificationManager.IMPORTANCE_HIGH)
        )
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setContentTitle("VoxTrap")
            .setContentText("VoxTrap: this call looks suspicious")
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIF_ID, notification)
        EventLog.add(TAG, "PIPE suspicious notification posted")
    }

    // ---- Small helpers ----

    private fun publish(result: RuleResult) {
        val labels = result.hits
            .map { it.concept }
            .distinct()
            .map { RuleEngine.CONCEPT_LABEL[it] ?: it }
        ui.post {
            PipelineState.score = result.score
            PipelineState.level = result.level
            PipelineState.conceptLabels = labels
        }
    }

    private fun postStatus(status: String) {
        ui.post { PipelineState.status = status }
    }

    /** Sets PipelineState.status on the main thread. Safe from any thread. */
    fun setStatus(status: String) = postStatus(status)

    private fun rms(pcm: ShortArray): Double {
        if (pcm.isEmpty()) return 0.0
        var sum = 0.0
        for (s in pcm) {
            val d = s / 32768.0
            sum += d * d
        }
        return sqrt(sum / pcm.size)
    }

    private fun isDebuggable(context: Context): Boolean =
        (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
}