package com.example.voxtrap

/**
 * Kotlin side of the native whisper.cpp library (libvoxwhisper.so, chunk 8a).
 *
 * The library is built from android/third_party/whisper.cpp and loaded once on
 * first use. If loading fails the app keeps running: every caller must check
 * [available] first, because the external functions would throw otherwise.
 *
 * The JNI names follow this object's class name:
 *   Java_com_example_voxtrap_WhisperLib_initContext  ... and so on.
 */
object WhisperLib {

    /** True when libvoxwhisper.so loaded. Read-only after startup. */
    val available: Boolean

    init {
        var ok = false
        try {
            System.loadLibrary("voxwhisper")
            ok = true
        } catch (t: Throwable) {
            EventLog.add("WHISPER", "lib load failed: ${t.javaClass.simpleName}: ${t.message}")
        }
        available = ok
    }

    /** Load a ggml model file. Returns 0 when the model cannot be loaded. */
    external fun initContext(modelPath: String): Long

    /** Free a context returned by [initContext]. 0 is ignored. */
    external fun freeContext(contextPtr: Long)

    /**
     * Transcribe 16 kHz mono float samples. Returns "" on any error.
     * [prompt] is only used when it is not empty.
     * [audioCtx] > 0 overrides whisper's audio context size; 0 keeps the default.
     */
    external fun transcribe(
        contextPtr: Long,
        samples: FloatArray,
        lang: String,
        nThreads: Int,
        prompt: String,
        audioCtx: Int
    ): String

    /** whisper.cpp build/CPU information, for the debug screen. */
    external fun systemInfo(): String
}
