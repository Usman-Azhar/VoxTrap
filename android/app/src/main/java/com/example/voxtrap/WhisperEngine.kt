package com.example.voxtrap

import android.content.Context
import android.os.SystemClock
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** What came back from one transcription. Text is empty when nothing worked. */
data class SttResult(val text: String, val millis: Long)

/**
 * Speech to text with the native whisper.cpp library (chunk 8b).
 *
 * Everything stays in memory: the model file is read by whisper.cpp, the audio
 * arrives as a ShortArray and the text is returned as a String. Nothing is
 * written to disk and nothing goes over the network.
 *
 * One model per app process: use [WhisperEngine.instance] so later chunks share
 * the same loaded context. All calls into the native library are serialised by
 * one lock, because whisper.cpp must not be used from two threads at once.
 */
class WhisperEngine private constructor(private val context: Context) {

    // Guards both the context pointer and the native calls: one at a time.
    private val lock = Any()

    // One load per process at a time, so two threads never read the model twice.
    private val loadGuard = AtomicBoolean(false)

    // 0 means "no model loaded".
    @Volatile
    private var contextPtr: Long = 0L

    // True while a load is reading the file (before the lock is taken).
    @Volatile
    private var loadRunning = false

    /** True while a model is in memory. Does not wait for the lock. */
    val isLoaded: Boolean
        get() = contextPtr != 0L

    /** True while a load is running. Checked by the worker before it waits. */
    val isLoading: Boolean
        get() = loadRunning

    /** "loaded", "loading" or "missing", for the pipeline diagnostic line. */
    val stateText: String
        get() = when {
            isLoaded -> "loaded"
            isLoading -> "loading"
            else -> "missing"
        }

    /**
     * Load a model file from the app's external files directory
     * (/sdcard/Android/data/com.example.voxtrap/files/).
     * An already loaded model is freed first. False on any failure.
     *
     * Only one load runs per process: a second caller gets false at once
     * instead of reading the same file twice.
     */
    fun load(modelFileName: String): Boolean {
        if (!loadGuard.compareAndSet(false, true)) {
            EventLog.add(TAG, "another model load is already running - skipped")
            return false
        }
        loadRunning = true
        try {
            return synchronized(lock) { loadLocked(modelFileName) }
        } finally {
            loadRunning = false
            loadGuard.set(false)
        }
    }

    // Called with lock held and loadGuard taken.
    private fun loadLocked(modelFileName: String): Boolean {
        if (!WhisperLib.available) {
            EventLog.add(TAG, "native library not loaded - cannot load a model")
            return false
        }

        val dir = context.getExternalFilesDir(null)
        if (dir == null) {
            EventLog.add(TAG, "external files directory is not available")
            return false
        }

        val file = File(dir, modelFileName)
        if (!file.isFile) {
            EventLog.add(
                TAG,
                "model missing - run: adb push <file> /sdcard/Android/data/com.example.voxtrap/files/"
            )
            return false
        }

        // A new model replaces the old one, so only one stays in memory.
        if (contextPtr != 0L) {
            try {
                WhisperLib.freeContext(contextPtr)
            } catch (t: Throwable) {
                EventLog.add(TAG, "freeContext failed: ${t.javaClass.simpleName}")
            }
            contextPtr = 0L
        }

        val started = SystemClock.elapsedRealtime()
        val ptr = try {
            WhisperLib.initContext(file.absolutePath)
        } catch (t: Throwable) {
            EventLog.add(TAG, "initContext failed: ${t.javaClass.simpleName}")
            0L
        }
        val millis = SystemClock.elapsedRealtime() - started

        if (ptr == 0L) {
            EventLog.add(TAG, "model could not be loaded: $modelFileName")
            return false
        }

        contextPtr = ptr
        val sizeMb = file.length() / (1024.0 * 1024.0)
        EventLog.add(
            TAG,
            String.format(
                Locale.US,
                "model loaded in %.1f s: %s (%.1f MB)",
                millis / 1000.0,
                modelFileName,
                sizeMb
            )
        )
        return true
    }

    /**
     * Transcribe 16 kHz mono PCM16 samples. Empty text when no model is loaded.
     * Serialised with [load] and [close] by one lock.
     */
    fun transcribe(
        pcm: ShortArray,
        lang: String = "ur",
        threads: Int = 4,
        prompt: String = "",
        audioCtx: Int = 0
    ): SttResult = synchronized(lock) {
        if (contextPtr == 0L) {
            return SttResult("", 0L)
        }
        if (pcm.isEmpty()) {
            return SttResult("", 0L)
        }

        // whisper.cpp wants 32-bit floats in the range -1..1.
        val samples = FloatArray(pcm.size) { pcm[it] / 32768f }

        val started = SystemClock.elapsedRealtime()
        val text = try {
            WhisperLib.transcribe(contextPtr, samples, lang, threads, prompt, audioCtx)
        } catch (t: Throwable) {
            EventLog.add(TAG, "transcribe failed: ${t.javaClass.simpleName}")
            ""
        }
        SttResult(text, SystemClock.elapsedRealtime() - started)
    }

    /** Free the model. Safe to call twice; the engine can load again after. */
    fun close() = synchronized(lock) {
        if (contextPtr != 0L) {
            try {
                WhisperLib.freeContext(contextPtr)
            } catch (t: Throwable) {
                EventLog.add(TAG, "freeContext failed: ${t.javaClass.simpleName}")
            }
            contextPtr = 0L
        }
    }

    companion object {
        private const val TAG = "STT"

        @Volatile
        private var shared: WhisperEngine? = null

        /** One engine per app process, so the model stays loaded between screens. */
        fun instance(context: Context): WhisperEngine {
            return shared ?: synchronized(this) {
                shared ?: WhisperEngine(context.applicationContext).also { shared = it }
            }
        }
    }
}
