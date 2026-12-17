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
import java.io.File
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Call audio -> speech to text -> rules -> action. Everything in memory.
 *
 * - GateRecorder calls onAudio() for every 0.5 s block.
 * - Blocks become 6 s chunks (1 s overlap). One worker thread transcribes them.
 * - The last 5 accepted texts (about 30 s) are scored together.
 * - Transcript text is logged only in debuggable builds.
 *
 * Every stage logs a line with the tag "PIPE", also in release builds, so a
 * dropped chunk or a missing model can always be seen in Logcat. The only
 * thing never logged in release is the transcript text itself.
 */
object LivePipeline {

    private const val TAG = "PIPE"
    private const val SAMPLE_RATE = 16000
    private const val CHUNK_SAMPLES = PipelineConfig.CHUNK_SECONDS * SAMPLE_RATE
    private const val OVERLAP_SAMPLES = PipelineConfig.OVERLAP_SECONDS * SAMPLE_RATE
    private const val MIN_RMS = 0.006
    private const val MAX_WAITING = 2
    private const val WINDOW_CHUNKS = 5
    private const val CHANNEL_ID = "voxtrap_alerts"
    private const val NOTIF_ID = 8
    private const val DIAG_INTERVAL_MS = 5000L

    /** The tag of the accessibility recorder: the one that hears call audio. */
    private const val ACC_SOURCE = "ACC"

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
        val number: Int,
        /** Loudest 0.5 s block in this chunk (rms). */
        val maxBlockRms: Double,
        /** True for the debug self-test: never cuts a call. */
        val selfTest: Boolean
    )

    private val ui = Handler(Looper.getMainLooper())
    private val stateLock = Any()
    private val workerLock = Any()
    private val queue = LinkedBlockingQueue<Chunk>()

    @Volatile
    private var appContext: Context? = null

    // ---- Guarded by stateLock ----
    private val chunkBuf = ShortArray(CHUNK_SAMPLES)
    private var filled = 0
    private var generation = 0
    private var chunkCounter = 0
    private var activeSource: String? = null
    private var ignoredSourceLogged = false
    private var chunkMaxBlockRms = 0.0
    private val window = ArrayDeque<String>()
    private var cutDone = false
    private var notified = false

    // Read without the lock for the diagnostic line, so it is volatile.
    @Volatile
    private var worker: Thread? = null

    // ---- Called by the recorder thread ----

    /**
     * Collects audio while a call is answered. The accessibility recorder
     * ("ACC") is preferred while it runs, so the old foreground recorder can
     * never win the race and block the audio that really works in a call.
     */
    fun onAudio(block: ShortArray, read: Int, context: Context, source: String) {
        if (CallSession.state != CallStateMonitor.State.OFFHOOK) return
        if (read <= 0) return
        appContext = context.applicationContext

        // Level of this 0.5 s block. The chunk keeps the loudest one, so a
        // chunk with one loud block is not thrown away as quiet.
        val blockRms = rms(block, read)

        synchronized(stateLock) {
            if (!acceptSource(source)) return
            ensureWorker()

            if (blockRms > chunkMaxBlockRms) chunkMaxBlockRms = blockRms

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
                        chunkCounter,
                        chunkMaxBlockRms,
                        false
                    )
                    // Keep the last second as the start of the next chunk.
                    System.arraycopy(
                        chunkBuf, CHUNK_SAMPLES - OVERLAP_SAMPLES,
                        chunkBuf, 0, OVERLAP_SAMPLES
                    )
                    filled = OVERLAP_SAMPLES
                    chunkMaxBlockRms = 0.0
                    submit(chunk)
                }
            }
        }
    }

    // Called inside stateLock. False when this recorder must not feed the pipeline.
    private fun acceptSource(source: String): Boolean {
        val accRunning = VoxAccessibilityService.instance != null
        if (accRunning && source != ACC_SOURCE) {
            // The accessibility recorder is the one that hears a call, so the
            // foreground recorder is ignored. Say so once per call.
            if (!ignoredSourceLogged) {
                ignoredSourceLogged = true
                EventLog.add(TAG, "PIPE source=$source ignored (accessibility recorder is active)")
            }
            return false
        }

        val active = activeSource
        if (active == null) {
            activeSource = source
            EventLog.add(TAG, "PIPE source=$source")
            return true
        }
        if (active != source) {
            if (!ignoredSourceLogged) {
                ignoredSourceLogged = true
                EventLog.add(TAG, "PIPE source=$source ignored (already using $active)")
            }
            return false
        }
        return true
    }

    // Safe from any thread: the queue is a concurrent queue and the rest is
    // already packed into the chunk.
    private fun submit(chunk: Chunk) {
        if (chunk.selfTest) {
            // The synthetic self-test audio skips the quiet filter on purpose.
            queue.add(chunk)
            EventLog.add(
                TAG,
                String.format(
                    Locale.US,
                    "%s enqueued maxBlockRms=%.4f",
                    label(chunk), chunk.maxBlockRms
                )
            )
            dropOldChunks()
            return
        }

        if (chunk.maxBlockRms < MIN_RMS) {
            EventLog.add(
                TAG,
                String.format(
                    Locale.US,
                    "PIPE skip quiet chunk %d maxBlockRms=%.4f",
                    chunk.number, chunk.maxBlockRms
                )
            )
            return
        }

        queue.add(chunk)
        EventLog.add(
            TAG,
            String.format(
                Locale.US,
                "PIPE chunk %d enqueued maxBlockRms=%.4f",
                chunk.number, chunk.maxBlockRms
            )
        )
        dropOldChunks()
    }

    private fun dropOldChunks() {
        while (queue.size > MAX_WAITING) {
            queue.poll()
            EventLog.add(TAG, "PIPE backlog: dropped a chunk")
        }
    }

    /** Safe from any thread. Starts the one worker thread when it is not running. */
    private fun ensureWorker() {
        synchronized(workerLock) {
            val existing = worker
            if (existing != null && existing.isAlive) return
            if (existing != null) {
                // Only happens after a real failure: say it loudly.
                EventLog.add(TAG, "PIPE worker was not alive - starting a new one")
            }

            val t = Thread {
                while (true) {
                    val chunk = try {
                        queue.take()
                    } catch (e: InterruptedException) {
                        return@Thread
                    }
                    // One bad chunk must never kill the worker.
                    try {
                        process(chunk)
                    } catch (e: Throwable) {
                        EventLog.add(
                            TAG,
                            "PIPE ERROR chunk ${chunk.number} " +
                                "${e.javaClass.name}: ${e.message}"
                        )
                    }
                }
            }
            t.isDaemon = true
            t.name = "VoxPipeline"
            worker = t
            t.start()
            EventLog.add(TAG, "PIPE worker started")
        }
    }

    // ---- Worker thread ----

    private fun process(chunk: Chunk) {
        val name = label(chunk)

        // Logged before the native call: if whisper.cpp crashes the process,
        // this line is the last thing in Logcat.
        EventLog.add(TAG, "$name start")

        val ctx = appContext
        if (ctx == null) {
            EventLog.add(TAG, "$name dropped: no context yet")
            return
        }

        RuleEngine.load(ctx)

        // The worker never assumes the model is in memory: a call can start
        // without MainActivity's Start button ever being pressed.
        if (!ensureModel(ctx, name)) return

        val result = WhisperEngine.instance(ctx).transcribe(
            chunk.pcm,
            "ur",
            PipelineConfig.threads,
            "",
            PipelineConfig.audioCtx
        )
        val sttSeconds = result.millis / 1000.0

        val text = result.text.trim()
        val words = if (text.isEmpty()) 0 else text.split(Regex("\\s+")).count { it.isNotEmpty() }
        val sttLine = String.format(Locale.US, "%s stt=%.1fs words=%d", name, sttSeconds, words)
        // Transcript text only in a debuggable build.
        EventLog.add(TAG, if (isDebuggable(ctx)) "$sttLine text=$text" else sttLine)

        if (sttSeconds > CHUNK_SAMPLES.toDouble() / SAMPLE_RATE) {
            EventLog.add(TAG, "PIPE slow: stt took longer than the chunk length")
        }

        if (text.isEmpty()) {
            if (result.millis == 0L) {
                // The engine returns at once when no model is loaded.
                postStatus("Model missing")
            }
            EventLog.add(TAG, "$name rejected: empty")
            return
        }

        val reason = rejectReason(text)
        if (reason != null) {
            EventLog.add(TAG, "$name rejected: $reason")
            return
        }
        EventLog.add(TAG, "$name accepted")

        val joined: String? = synchronized(stateLock) {
            if (!chunk.selfTest && chunk.gen != generation) {
                null // the call ended while we were transcribing
            } else {
                window.addLast(text)
                while (window.size > WINDOW_CHUNKS) window.removeFirst()
                window.joinToString(" ")
            }
        }
        if (joined == null) {
            EventLog.add(TAG, "$name dropped: call ended while transcribing")
            return
        }

        val scored = RuleEngine.score(joined)
        val latency = (SystemClock.elapsedRealtime() - chunk.endedAt) / 1000.0
        val ids = scored.hits.joinToString(",") { it.id }.ifEmpty { "none" }

        EventLog.add(
            TAG,
            String.format(
                Locale.US,
                "%s score=%d level=%s rules=%s latency=%.1fs",
                name, scored.score, scored.level.name, ids, latency
            )
        )
        if (isDebuggable(ctx)) {
            EventLog.add(TAG, "PIPE text: $text")
        }

        val stillCurrent = synchronized(stateLock) { chunk.selfTest || chunk.gen == generation }
        if (!stillCurrent) {
            EventLog.add(TAG, "$name dropped: call ended before the action")
            return
        }

        publish(scored)
        act(ctx, scored, if (chunk.selfTest) "selftest" else "live", allowCut = !chunk.selfTest)
    }

    /**
     * Makes sure a model is in memory before the worker transcribes.
     * Loads it here, in the worker, when nobody else has. False = drop the chunk.
     */
    private fun ensureModel(ctx: Context, name: String): Boolean {
        val engine = WhisperEngine.instance(ctx)
        if (engine.isLoaded) return true

        if (engine.isLoading) {
            // Another thread is reading the file right now. Do not wait behind
            // it and do not start a second load.
            EventLog.add(TAG, "$name dropped: model is still loading")
            postStatus("Model loading")
            return false
        }

        val dir = ctx.getExternalFilesDir(null)
        val file = if (dir == null) null else File(dir, modelFile)
        if (file == null || !file.isFile) {
            EventLog.add(TAG, "MODEL missing: $modelFile")
            postStatus("Model missing")
            EventLog.add(TAG, "$name dropped: model missing")
            return false
        }

        EventLog.add(TAG, "MODEL loading in worker: $modelFile")
        val started = SystemClock.elapsedRealtime()
        val ok = engine.load(modelFile)
        val seconds = (SystemClock.elapsedRealtime() - started) / 1000.0
        if (!ok) {
            EventLog.add(
                TAG,
                String.format(Locale.US, "MODEL load failed after %.1f s: %s", seconds, modelFile)
            )
            postStatus("Model missing")
            EventLog.add(TAG, "$name dropped: model load failed")
            return false
        }

        val sizeMb = file.length() / (1024.0 * 1024.0)
        EventLog.add(
            TAG,
            String.format(
                Locale.US,
                "MODEL loaded in %.1f s size=%.1f MB (worker)",
                seconds, sizeMb
            )
        )
        return true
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
        act(ctx, scored, "fake", allowCut = true)
    }

    /**
     * DEBUG self-test: pushes 6 s of made-up audio through the same queue,
     * worker, model check, speech to text, filters and rules as a real chunk.
     * The chunk is marked self-test, so it never ends a call.
     */
    fun runSelfTest(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx

        EventLog.add(TAG, "PIPE selftest: generating 6 s of synthetic audio")
        val pcm = syntheticAudio()
        val level = rms(pcm)
        EventLog.add(
            TAG,
            String.format(
                Locale.US,
                "PIPE selftest: %d samples rms=%.4f",
                pcm.size, level
            )
        )

        // The worker must run even when no call is active.
        ensureWorker()

        val chunk = synchronized(stateLock) {
            chunkCounter++
            Chunk(
                pcm,
                SystemClock.elapsedRealtime(),
                generation,
                chunkCounter,
                level,
                true
            )
        }
        submit(chunk)
        logDiag("selftest")
    }

    /** Six tones between 150 and 3000 Hz with a slow envelope, rms about 0.03. */
    private fun syntheticAudio(): ShortArray {
        val tones = doubleArrayOf(150.0, 420.0, 900.0, 1500.0, 2300.0, 3000.0)
        val out = ShortArray(CHUNK_SAMPLES)
        for (i in out.indices) {
            val t = i / SAMPLE_RATE.toDouble()
            var v = 0.0
            for (f in tones) v += sin(2.0 * PI * f * t)
            v /= tones.size
            val envelope = 0.6 + 0.4 * sin(2.0 * PI * 0.2 * t)
            val sample = v * envelope * 0.15 * 32768.0
            out[i] = sample.toInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    // ---- Start / stop / reset ----

    /** Call when protection starts: loads the model on a background thread. */
    fun startProtection(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        postStatus("Listening")
        Thread {
            val engine = WhisperEngine.instance(ctx)
            if (engine.isLoaded) {
                EventLog.add("MODEL", "MODEL already loaded")
                return@Thread
            }
            EventLog.add("MODEL", "MODEL loading on start")
            val ok = engine.load(modelFile)
            postStatus(if (ok) "Listening" else "Model missing")
        }.start()
    }

    /** Call when protection stops. */
    fun stopProtection() {
        postStatus("Idle")
        reset("protection stopped")
    }

    /** Clears window, queue, state and flags. Call when the call goes IDLE. */
    fun reset(reason: String = "call ended") {
        EventLog.add(TAG, "PIPE reset ($reason)")
        synchronized(stateLock) {
            generation++
            queue.clear()
            filled = 0
            chunkCounter = 0
            activeSource = null
            ignoredSourceLogged = false
            chunkMaxBlockRms = 0.0
            window.clear()
            cutDone = false
            notified = false
        }
        ui.post {
            PipelineState.score = 0
            PipelineState.level = Verdict.SAFE
            PipelineState.conceptLabels = emptyList()
            PipelineState.cutScoreThisCall = 0
        }
    }

    // ---- Call state diagnostics ----

    private val diagHandler = Handler(Looper.getMainLooper())

    private val diagTick = object : Runnable {
        override fun run() {
            logDiag("during call")
            if (CallSession.state == CallStateMonitor.State.OFFHOOK) {
                diagHandler.postDelayed(this, DIAG_INTERVAL_MS)
            }
        }
    }

    /**
     * Called by ModelKeeper for every call state change (already de-duplicated).
     * Writes one "PIPE diag" line at the state change and every 5 s in a call.
     */
    fun onCallState(context: Context, state: CallStateMonitor.State) {
        appContext = context.applicationContext
        diagHandler.removeCallbacks(diagTick)
        logDiag(state.name)
        if (state == CallStateMonitor.State.OFFHOOK) {
            diagHandler.postDelayed(diagTick, DIAG_INTERVAL_MS)
        }
    }

    private fun logDiag(whenText: String) {
        val ctx = appContext
        val model = if (ctx == null) "missing" else WhisperEngine.instance(ctx).stateText
        val source = synchronized(stateLock) { activeSource } ?: "none"
        val workerText = if (worker?.isAlive == true) "alive" else "dead"
        EventLog.add(
            TAG,
            "PIPE diag ($whenText): model=$model source=$source " +
                "state=${CallSession.state.name} worker=$workerText " +
                "queue=${queue.size} autoCut=${PipelineState.autoCut}"
        )
    }

    // ---- Actions (shared by audio and fake text) ----

    private fun act(
        context: Context,
        result: RuleResult,
        source: String,
        allowCut: Boolean
    ) {
        val state = CallSession.state
        val inCall = state == CallStateMonitor.State.OFFHOOK
        val autoCut = PipelineState.autoCut

        var doCut = false
        var doNotify = false
        var cutDoneBefore = false
        var reason: String? = null

        // Only decide here; the slow work (endCall, notification) runs outside the lock.
        synchronized(stateLock) {
            cutDoneBefore = cutDone
            when {
                !allowCut -> reason = "self-test never cuts"
                result.level != Verdict.SCAM -> reason = "level ${result.level.name}"
                !inCall -> reason = "not in an answered call"
                !autoCut -> reason = "auto-cut is off"
                cutDone -> reason = "already cut in this call"
                else -> {
                    cutDone = true
                    doCut = true
                }
            }
            if (result.level == Verdict.SUSPICIOUS && inCall && !notified) {
                notified = true
                doNotify = true
            }
        }

        val outcome = if (doCut) "CUT" else "no cut ($reason)"
        EventLog.add(
            TAG,
            String.format(
                Locale.US,
                "PIPE action: level=%s score=%d autoCut=%b state=%s cutDone=%b -> %s src=%s",
                result.level.name, result.score, autoCut, state.name, cutDoneBefore, outcome, source
            )
        )

        if (doCut) {
            EventLog.add(TAG, "PIPE cutting call ($source), score=${result.score}")
            PipelineState.cutScoreThisCall = result.score
            // Safe from the worker thread: endCall() only talks to TelecomManager.
            VerdictHandler.handle(context, Verdict.SCAM, result.score)
        }
        if (doNotify) {
            EventLog.add(TAG, "PIPE action: notified")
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

    /** "PIPE chunk 3" for a real chunk, "PIPE selftest chunk 3" for the self-test. */
    private fun label(chunk: Chunk): String =
        if (chunk.selfTest) "PIPE selftest chunk ${chunk.number}"
        else "PIPE chunk ${chunk.number}"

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

    private fun rms(pcm: ShortArray, count: Int = pcm.size): Double {
        val n = minOf(count, pcm.size)
        if (n <= 0) return 0.0
        var sum = 0.0
        for (i in 0 until n) {
            val d = pcm[i] / 32768.0
            sum += d * d
        }
        return sqrt(sum / n)
    }

    private fun isDebuggable(context: Context): Boolean =
        (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
}
