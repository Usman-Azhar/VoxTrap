package com.example.voxtrap

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Process
import android.os.SystemClock
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import java.util.Arrays
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

// DEBUG ONLY: saves audio to app storage for quality testing; disabled in release
// builds; the product never stores audio.

/**
 * Records from the microphone and prints numbers for the gate test.
 *
 * One class is used twice:
 * - the foreground service, tag "MIC"
 * - the accessibility debug service, tag "ACC"
 *
 * Behaviour is the same in both: 0.5 s blocks, RMS and peak in the log, the last
 * 10 seconds kept in a in-memory ring buffer, and a GATE verdict when a call ends.
 *
 * Nothing is written to disk, except the optional debug clip, which is saved only
 * when the debug button is pressed in a debuggable build (see saveDebugClip).
 */
class GateRecorder(
    private val context: Context,
    private val sourceName: String,
    private val recordMode: String,
    private val tag: String
) {

    // Counters for the current call, readable for debugging.
    @Volatile
    var maxRmsDuringCall: Float = 0f
        private set

    @Volatile
    var blocksDuringCall: Int = 0
        private set

    @Volatile
    var blocksSilencedDuringCall: Int = 0
        private set

    @Volatile
    var blocksBelowThreshold: Int = 0
        private set

    // Blocks loud enough to be speech (rms >= SPEECH_RMS). A single knock
    // should not be enough to pass, so the verdict needs several of these.
    @Volatile
    var speechBlocksDuringCall: Int = 0
        private set

    private var recordThread: Thread? = null
    private var audioRecord: AudioRecord? = null

    // True while the worker thread should keep reading.
    @Volatile
    private var running = false

    // Last 10 seconds of audio, in memory only. Wiped on stop.
    // The record thread writes while the UI thread reads, so every access to
    // ringBuffer / ringPos / ringFilled happens inside ringLock.
    private var ringBuffer: ShortArray? = null
    private var ringPos = 0

    // How many samples were really written since start (never more than the
    // buffer size). Samples after this point were never recorded, so they must
    // not be handed out as audio.
    private var ringFilled = 0

    // ONE lock for both directions: record thread writes, UI thread copies.
    private val ringLock = Any()

    // Call state we saw before, so we only judge the gate when a call ends.
    private var previousCallState = CallStateMonitor.State.IDLE

    init {
        // Allocate the debug buffer only in a debuggable build.
        ensureDebugClip(context)
    }

    /** Start the test. ALWAYS records from now; AT_ANSWER waits for the call. */
    fun start() {
        lastVerdict.value = "none yet"
        if (recordMode == MODE_ALWAYS) {
            startRecording()
        }
    }

    /** Stop recording and wipe the buffer. Safe to call twice. */
    fun stop() {
        stopRecording()
    }

    /** Every call state change goes here; this starts, stops and judges. */
    fun onCallState(state: CallStateMonitor.State) {
        val previous = previousCallState
        previousCallState = state

        val callEnded = state == CallStateMonitor.State.IDLE &&
            previous != CallStateMonitor.State.IDLE

        // Judge the gate before the counters are reset.
        if (callEnded) {
            logVerdict()
            resetCallCounters()
            LivePipeline.reset()
        }

        if (recordMode == MODE_AT_ANSWER) {
            if (state == CallStateMonitor.State.OFFHOOK) {
                startRecording()
            }
            if (callEnded) {
                stopRecording()
            }
        }
    }

    // ---- Recording ----

    private fun startRecording() {
        if (audioRecord != null) return

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            EventLog.add(tag, "RECORD_AUDIO missing")
            return
        }

        val audioSource = when (sourceName) {
            SOURCE_VOICE_RECOGNITION -> MediaRecorder.AudioSource.VOICE_RECOGNITION
            SOURCE_UNPROCESSED -> MediaRecorder.AudioSource.UNPROCESSED
            SOURCE_VOICE_COMMUNICATION -> MediaRecorder.AudioSource.VOICE_COMMUNICATION
            else -> MediaRecorder.AudioSource.MIC
        }

        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val bufferBytes = max(minBuffer * 2, SAMPLE_RATE * 2)

        val record = AudioRecord.Builder()
            .setAudioSource(audioSource)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build()
            )
            .setBufferSizeInBytes(bufferBytes)
            .build()

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            EventLog.add(tag, "AudioRecord not initialized")
            record.release()
            return
        }

        record.startRecording()
        audioRecord = record

        synchronized(ringLock) {
            ringBuffer = ShortArray(SAMPLE_RATE * 10) // 10 seconds
            ringPos = 0
            ringFilled = 0
        }

        // A new recording starts a new debug clip, so calls never mix.
        if (debugClip != null) {
            clearDebugClip()
        }

        running = true
        recordThread = Thread { readLoop(record) }.also { it.start() }

        // One header per recording, so a log file says which run it belongs to.
        EventLog.add(
            tag,
            String.format(
                Locale.US,
                "RUN START src=%s mode=%s device=%s %s api=%d",
                sourceName,
                recordMode,
                Build.MANUFACTURER,
                Build.MODEL,
                Build.VERSION.SDK_INT
            )
        )

        EventLog.add(tag, "recording started src=$sourceName mode=$recordMode")

        if (recordMode == MODE_AT_ANSWER) {
            EventLog.add(tag, "AUTO answered: recording started src=$sourceName")
        }
    }

    /** Reads 0.5 s blocks and prints RMS / peak for each one. */
    private fun readLoop(record: AudioRecord) {
        val block = ShortArray(BLOCK_SHORTS)
        val startedAt = SystemClock.elapsedRealtime()
        var lastIdleLog = 0L
        var blocksSeen = 0
        var silenceWarned = false

        while (running) {
            val read = record.read(block, 0, block.size)
            if (read <= 0) {
                if (read < 0) break // real read error
                continue
            }

            // rms = sqrt(mean of squared samples), peak = loudest sample.
            var sum = 0.0
            var peakAbs = 0
            for (i in 0 until read) {
                val v = block[i].toInt()
                val d = v / 32768.0
                sum += d * d
                if (abs(v) > peakAbs) peakAbs = abs(v)
            }
            val rms = sqrt(sum / read)
            val peak = peakAbs / 32768.0

            writeRingBuffer(block, read)
            LivePipeline.onAudio(block, read, context, tag)
            writeDebugClip(block, read)

            // API 29: tells us if Android silenced our recording.
            val silenced = record.activeRecordingConfiguration?.isClientSilenced

            // Auto mode: warn once if Android silences the first blocks.
            if (recordMode == MODE_AT_ANSWER && blocksSeen < 4) {
                blocksSeen++
                if (silenced == true && !silenceWarned) {
                    silenceWarned = true
                    EventLog.add(tag, "AUTO audio silenced!")
                }
            }

            val inCall = CallSession.state != CallStateMonitor.State.IDLE
            val now = SystemClock.elapsedRealtime()

            if (inCall) {
                blocksDuringCall++
                if (rms > maxRmsDuringCall) maxRmsDuringCall = rms.toFloat()
                if (silenced == true) blocksSilencedDuringCall++
                if (rms < BELOW_THRESHOLD) blocksBelowThreshold++
                if (rms >= SPEECH_RMS) speechBlocksDuringCall++
                logBlock(record, rms, peak, silenced)
            } else {
                // Idle: log the first few blocks (self-test) then once every 5 seconds.
                val warmUp = now - startedAt < 5000
                if (warmUp || now - lastIdleLog >= 5000) {
                    lastIdleLog = now
                    logBlock(record, rms, peak, silenced)
                }
            }
        }
    }

    private fun logBlock(record: AudioRecord, rms: Double, peak: Double, silenced: Boolean?) {
        val audioManager = context.getSystemService(AudioManager::class.java)
        val audioMode = when (audioManager.mode) {
            AudioManager.MODE_NORMAL -> "MODE_NORMAL"
            AudioManager.MODE_IN_CALL -> "MODE_IN_CALL"
            AudioManager.MODE_IN_COMMUNICATION -> "MODE_IN_COMMUNICATION"
            else -> "other"
        }

        // Extra fields for the audio diagnosis: recorder state, what Android says
        // it is capturing, from which device, and whether we are in front.
        val recState = if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
            "RECORDING"
        } else {
            "STOPPED"
        }

        val config = record.activeRecordingConfiguration
        val cfgSrc = config?.clientAudioSource?.toString() ?: "none"
        val dev = config?.audioDevice?.type?.toString() ?: "none"

        // Why the block is quiet: platform mute, or the input gave us zeros.
        val reason = when {
            silenced == true -> " reason=platform-muted"
            silenced == false && rms < 0.0005 -> " reason=zero-input"
            else -> ""
        }

        EventLog.add(
            tag,
            String.format(
                Locale.US,
                "src=%s mode=%s rms=%.4f peak=%.3f silenced=%s audioMode=%s speaker=%b " +
                    "rec=%s cfgSrc=%s dev=%s fg=%b vis=%b a11y=%b%s",
                sourceName,
                recordMode,
                rms,
                peak,
                silenced?.toString() ?: "unknown",
                audioMode,
                audioManager.isSpeakerphoneOn,
                recState,
                cfgSrc,
                dev,
                isAppForeground(),
                MainActivity.isResumed,
                AccessibilityStatus.isEnabled(context),
                reason
            )
        )
    }

    /** True when this app process has foreground importance right now. */
    private fun isAppForeground(): Boolean {
        val manager = context.getSystemService(ActivityManager::class.java)
        val pid = Process.myPid()
        val processes = manager.runningAppProcesses ?: return false
        for (p in processes) {
            if (p.pid == pid) {
                return p.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
            }
        }
        return false
    }

    /** Keeps the last 10 seconds of audio in a circle, in memory only. */
    private fun writeRingBuffer(block: ShortArray, read: Int) {
        synchronized(ringLock) {
            val buffer = ringBuffer ?: return
            for (i in 0 until read) {
                buffer[ringPos] = block[i]
                ringPos = (ringPos + 1) % buffer.size
            }
            ringFilled = minOf(ringFilled + read, buffer.size)
        }
    }

    /**
     * A copy of the newest [seconds] seconds (at most 10) of real audio,
     * oldest sample first. Only samples that were actually written are
     * returned, so the initial zeros never leak into a transcription.
     * Empty when nothing has been recorded yet.
     */
    fun snapshot(seconds: Int): ShortArray = synchronized(ringLock) {
        val buffer = ringBuffer
        if (buffer == null) {
            return@synchronized ShortArray(0)
        }
        val wanted = minOf(maxOf(seconds, 0), MAX_SNAPSHOT_SECONDS)
        val count = minOf(wanted * SAMPLE_RATE, ringFilled)
        if (count <= 0) {
            return@synchronized ShortArray(0)
        }

        // ringPos is the next slot to write, so the oldest kept sample is
        // count slots behind it (the buffer wraps, hence the modulo).
        val out = ShortArray(count)
        var index = (ringPos - count + buffer.size) % buffer.size
        for (i in 0 until count) {
            out[i] = buffer[index]
            index = (index + 1) % buffer.size
        }
        out
    }

    private fun stopRecording() {
        // Nothing to stop: do not print a fake "buffer wiped".
        if (audioRecord == null && recordThread == null) return

        running = false

        // stop() also unblocks a read() that is waiting for audio.
        audioRecord?.let { record ->
            if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                record.stop()
            }
        }
        recordThread?.join(1000)
        recordThread = null

        audioRecord?.release()
        audioRecord = null

        // Throw the audio away, in memory only.
        synchronized(ringLock) {
            ringBuffer?.let { Arrays.fill(it, 0) }
            ringBuffer = null
            ringPos = 0
            ringFilled = 0
        }

        EventLog.add(tag, "buffer wiped")
    }

    /**
     * Judge the call.
     *
     * A single loud block is not a pass: a knock or a tap can produce one.
     * We pass only when at least 10% of the call had speech-level audio
     * (minimum 2 blocks), and Android never silenced us.
     */
    private fun logVerdict() {
        val blocks = blocksDuringCall
        val needed = maxOf(2, (blocks * SPEECH_SHARE_PERCENT + 99) / 100)
        val speechPercent = if (blocks > 0) speechBlocksDuringCall * 100 / blocks else 0

        val verdict = when {
            blocksSilencedDuringCall > 0 -> "FAIL (silenced)"
            speechBlocksDuringCall >= needed -> "PASS"
            maxRmsDuringCall >= SPEECH_RMS -> "FAIL (too brief)"
            else -> "FAIL (no audio)"
        }
        lastVerdict.value = verdict

        EventLog.add(
            "GATE",
            String.format(
                Locale.US,
                "GATE: %s (maxRms=%.4f blocks=%d speech=%d (%d%%, need %d) silenced=%d below=%d)",
                verdict,
                maxRmsDuringCall,
                blocks,
                speechBlocksDuringCall,
                speechPercent,
                needed,
                blocksSilencedDuringCall,
                blocksBelowThreshold
            )
        )
    }

    private fun resetCallCounters() {
        maxRmsDuringCall = 0f
        blocksDuringCall = 0
        blocksSilencedDuringCall = 0
        blocksBelowThreshold = 0
        speechBlocksDuringCall = 0
    }

    companion object {
        const val SOURCE_MIC = "MIC"
        const val SOURCE_VOICE_RECOGNITION = "VOICE_RECOGNITION"
        const val SOURCE_UNPROCESSED = "UNPROCESSED"
        const val SOURCE_VOICE_COMMUNICATION = "VOICE_COMMUNICATION"

        const val MODE_AT_ANSWER = "AT_ANSWER"
        const val MODE_ALWAYS = "ALWAYS"

        private const val SAMPLE_RATE = 16000
        private const val BLOCK_SHORTS = 8000 // 0.5 seconds at 16 kHz

        /** The ring buffer holds 10 seconds; snapshots never ask for more. */
        private const val MAX_SNAPSHOT_SECONDS = 10

        private const val BELOW_THRESHOLD = 0.006f

        /** RMS at or above this counts as speech-level audio. */
        private const val SPEECH_RMS = 0.01f

        /** Share of the call that must reach SPEECH_RMS before we pass. */
        private const val SPEECH_SHARE_PERCENT = 10

        // ---- DEBUG ONLY audio clip ----
        // Nothing here exists in a release build: the buffer is allocated only
        // when the app is debuggable, and the file is written only on a button tap.
        // The product never stores audio.

        private const val DEBUG_CLIP_SECONDS = 60
        private const val DEBUG_CLIP_FILE = "debug_call.wav"
        private const val BYTES_PER_SAMPLE = 2

        private val debugClipLock = Any()

        // True once we have looked at the build flags.
        private var debugClipChecked = false

        // Set once per app process, so rotation does not delete a fresh clip.
        private var startupCleanupDone = false

        @Volatile
        private var debugClip: ShortArray? = null

        // Guarded by debugClipLock.
        private var debugClipPos = 0
        private var debugClipFilled = 0

        /** Allocate the debug buffer, but only in a debuggable build. */
        private fun ensureDebugClip(context: Context) {
            if (debugClipChecked) return
            debugClipChecked = true

            val flags = context.applicationInfo.flags
            if ((flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                debugClip = ShortArray(SAMPLE_RATE * DEBUG_CLIP_SECONDS)
                EventLog.add(
                    "DEBUG",
                    "debug clip buffer ready (max $DEBUG_CLIP_SECONDS s, memory only)"
                )
            }
        }

        /** Throw away the debug clip, e.g. when a new recording starts. */
        private fun clearDebugClip() {
            synchronized(debugClipLock) {
                debugClipPos = 0
                debugClipFilled = 0
            }
        }

        /** Keeps the newest audio in the debug clip. In memory only. */
        private fun writeDebugClip(block: ShortArray, read: Int) {
            val clip = debugClip ?: return
            synchronized(debugClipLock) {
                for (i in 0 until read) {
                    clip[debugClipPos] = block[i]
                    debugClipPos = (debugClipPos + 1) % clip.size
                }
                debugClipFilled = minOf(clip.size, debugClipFilled + read)
            }
        }

        /**
         * Write the buffered audio to filesDir/debug_call.wav.
         * DEBUG builds only; returns false when there is nothing to save.
         */
        fun saveDebugClip(context: Context): Boolean {
            val clip = debugClip
            if (clip == null) {
                EventLog.add("DEBUG", "debug clip is off (debug builds only)")
                return false
            }

            // Copy the newest samples out in the right order: oldest first.
            val samples = synchronized(debugClipLock) {
                if (debugClipFilled == 0) {
                    null
                } else {
                    val start = (debugClipPos - debugClipFilled + clip.size) % clip.size
                    ShortArray(debugClipFilled) { i -> clip[(start + i) % clip.size] }
                }
            }
            if (samples == null) {
                EventLog.add("DEBUG", "debug clip is empty - record something first")
                return false
            }

            val file = File(context.filesDir, DEBUG_CLIP_FILE)
            try {
                FileOutputStream(file).use { out ->
                    out.write(wavHeader(samples.size * BYTES_PER_SAMPLE))

                    // Write the samples as little-endian 16-bit PCM.
                    val bytes = ByteArray(4096)
                    var sampleIndex = 0
                    while (sampleIndex < samples.size) {
                        var byteIndex = 0
                        while (sampleIndex < samples.size && byteIndex + 1 < bytes.size) {
                            val v = samples[sampleIndex].toInt()
                            bytes[byteIndex] = (v and 0xFF).toByte()
                            bytes[byteIndex + 1] = ((v shr 8) and 0xFF).toByte()
                            byteIndex += 2
                            sampleIndex++
                        }
                        out.write(bytes, 0, byteIndex)
                    }
                }
            } catch (e: Exception) {
                EventLog.add("DEBUG", "debug clip save failed: ${e.javaClass.simpleName} ${e.message}")
                return false
            }

            val seconds = samples.size / SAMPLE_RATE
            EventLog.add("DEBUG", "debug clip saved: $seconds seconds -> files/$DEBUG_CLIP_FILE")
            EventLog.add(
                "DEBUG",
                "cmd /c \"adb exec-out run-as com.example.voxtrap cat files/debug_call.wav > debug_call.wav\""
            )
            return true
        }

        /**
         * Delete the saved clip. Called by the button and once at app start.
         * [quiet] keeps the app-start cleanup out of the on-screen log.
         */
        fun deleteDebugClip(context: Context, quiet: Boolean = false): Boolean {
            val file = File(context.filesDir, DEBUG_CLIP_FILE)
            if (!file.exists()) {
                if (!quiet) EventLog.add("DEBUG", "no debug clip to delete")
                return false
            }

            val deleted = file.delete()
            if (!quiet) {
                EventLog.add("DEBUG", if (deleted) "debug clip deleted" else "debug clip delete failed")
            }
            return deleted
        }

        /** Delete any leftover clip once per app process (not on rotation). */
        fun deleteDebugClipOnStart(context: Context) {
            if (startupCleanupDone) return
            startupCleanupDone = true

            // Allocate the buffer now, so the buttons work before any recording.
            ensureDebugClip(context)
            deleteDebugClip(context, quiet = true)
        }

        /** The 44-byte WAV header for 16 kHz mono 16-bit PCM. */
        private fun wavHeader(dataBytes: Int): ByteArray {
            val header = ByteArray(44)
            "RIFF".toByteArray(Charsets.US_ASCII).copyInto(header, 0)
            putIntLe(header, 4, 36 + dataBytes) // size of everything after this field
            "WAVE".toByteArray(Charsets.US_ASCII).copyInto(header, 8)
            "fmt ".toByteArray(Charsets.US_ASCII).copyInto(header, 12)
            putIntLe(header, 16, 16) // fmt chunk size
            putShortLe(header, 20, 1) // format: PCM
            putShortLe(header, 22, 1) // channels: mono
            putIntLe(header, 24, SAMPLE_RATE)
            putIntLe(header, 28, SAMPLE_RATE * BYTES_PER_SAMPLE) // byte rate
            putShortLe(header, 32, BYTES_PER_SAMPLE) // block align
            putShortLe(header, 34, 16) // bits per sample
            "data".toByteArray(Charsets.US_ASCII).copyInto(header, 36)
            putIntLe(header, 40, dataBytes)
            return header
        }

        private fun putIntLe(target: ByteArray, offset: Int, value: Int) {
            target[offset] = (value and 0xFF).toByte()
            target[offset + 1] = ((value shr 8) and 0xFF).toByte()
            target[offset + 2] = ((value shr 16) and 0xFF).toByte()
            target[offset + 3] = ((value shr 24) and 0xFF).toByte()
        }

        private fun putShortLe(target: ByteArray, offset: Int, value: Int) {
            target[offset] = (value and 0xFF).toByte()
            target[offset + 1] = ((value shr 8) and 0xFF).toByte()
        }

        /** Last gate verdict from any recorder, shown on the test screen. */
        val lastVerdict = mutableStateOf("none yet")
    }
}
