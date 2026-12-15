package com.example.voxtrap

/**
 * Live pipeline tuning, kept in memory only and never saved.
 *
 * The developer panel writes these fields while the app is running. The worker
 * reads them for every chunk, so a change takes effect without a rebuild.
 */
object PipelineConfig {

    /** Audio chunk length in seconds (read by LivePipeline). */
    const val CHUNK_SECONDS = 6

    /** Seconds of the previous chunk kept at the start of the next one. */
    const val OVERLAP_SECONDS = 1

    /** Number of whisper worker threads (default 4). */
    @Volatile
    var threads: Int = 4

    /** Encoder audio context size; 0 means whisper's default. */
    @Volatile
    var audioCtx: Int = 0
}
