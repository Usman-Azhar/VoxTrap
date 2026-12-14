package com.example.voxtrap

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps the Whisper model in memory only when it is needed:
 * - load when a call starts ringing (background thread)
 * - free 60 s after the call ends, unless a new ring arrives
 *
 * Also sets PipelineState.status from the call state.
 */
object ModelKeeper {

    private const val TAG = "MODEL"
    private const val FREE_DELAY_MS = 60_000L

    private val handler = Handler(Looper.getMainLooper())
    private val loading = AtomicBoolean(false)

    @Volatile
    private var appContext: Context? = null

    private val freeTask = Runnable {
        val ctx = appContext ?: return@Runnable
        if (CallSession.state != CallStateMonitor.State.IDLE) return@Runnable
        Thread { freeModel(ctx, true) }.start()
    }

    /** Called on every call state change. */
    fun onCallState(context: Context, state: CallStateMonitor.State) {
        val ctx = context.applicationContext
        appContext = ctx

        handler.removeCallbacks(freeTask)
        when (state) {
            CallStateMonitor.State.RINGING,
            CallStateMonitor.State.OFFHOOK -> ensureLoaded(ctx)

            CallStateMonitor.State.IDLE ->
                handler.postDelayed(freeTask, FREE_DELAY_MS)
        }
        LivePipeline.setStatus(statusFor(ctx, state))
    }

    /** Sets the status again from permissions, model file and call state. */
    fun refreshStatus(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        LivePipeline.setStatus(statusFor(ctx, CallSession.state))
    }

    /** The accessibility service stopped: free the model now. */
    fun onServiceStop() {
        handler.removeCallbacks(freeTask)
        LivePipeline.setStatus("Setup needed")
        val ctx = appContext ?: return
        Thread { freeModel(ctx, false) }.start()
    }

    // ---- Internals ----

    private fun statusFor(ctx: Context, state: CallStateMonitor.State): String {
        return when {
            !permissionsOk(ctx) -> "Setup needed"
            !modelFilePresent(ctx) -> "Model missing"
            state == CallStateMonitor.State.RINGING -> "Call in progress"
            state == CallStateMonitor.State.OFFHOOK -> "Listening to call"
            else -> "Protected"
        }
    }

    private fun permissionsOk(ctx: Context): Boolean {
        return granted(ctx, Manifest.permission.RECORD_AUDIO) &&
            granted(ctx, Manifest.permission.READ_PHONE_STATE)
    }

    private fun granted(ctx: Context, permission: String): Boolean {
        return ContextCompat.checkSelfPermission(ctx, permission) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun modelFilePresent(ctx: Context): Boolean {
        val dir = ctx.getExternalFilesDir(null) ?: return false
        return File(dir, LivePipeline.modelFile).isFile
    }

    private fun ensureLoaded(ctx: Context) {
        if (WhisperEngine.instance(ctx).isLoaded) return

        if (!modelFilePresent(ctx)) {
            EventLog.add(TAG, "MODEL missing: ${LivePipeline.modelFile}")
            return
        }

        // One load at a time.
        if (!loading.compareAndSet(false, true)) return

        Thread {
            try {
                val started = SystemClock.elapsedRealtime()
                val ok = WhisperEngine.instance(ctx).load(LivePipeline.modelFile)
                val seconds = (SystemClock.elapsedRealtime() - started) / 1000.0
                if (ok) {
                    EventLog.add(
                        TAG,
                        String.format(Locale.US, "MODEL loaded in %.1f s", seconds)
                    )
                } else {
                    EventLog.add(TAG, "MODEL load failed")
                    LivePipeline.setStatus("Model missing")
                }
            } catch (t: Throwable) {
                EventLog.add(TAG, "MODEL load error: ${t.javaClass.simpleName}")
                LivePipeline.setStatus("Model missing")
            } finally {
                loading.set(false)
            }
        }.start()
    }

    // Runs on a background thread: close() waits for a running transcription.
    private fun freeModel(ctx: Context, onlyWhenIdle: Boolean) {
        val engine = WhisperEngine.instance(ctx)
        if (!engine.isLoaded) return
        if (onlyWhenIdle && CallSession.state != CallStateMonitor.State.IDLE) return

        engine.close()
        EventLog.add(TAG, "MODEL freed")

        // A call started at the same moment: bring the model back.
        if (onlyWhenIdle && CallSession.state != CallStateMonitor.State.IDLE) {
            ensureLoaded(ctx)
        }
    }
}