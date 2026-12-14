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
 * Also sets PipelineState.status from the call state and drives the
 * "PIPE diag" lines in LivePipeline.
 *
 * Two call monitors (accessibility service and mic service) report the same
 * state twice, so every decision here is de-duplicated and logged.
 */
object ModelKeeper {

    private const val TAG = "MODEL"
    private const val FREE_DELAY_MS = 60_000L

    private val handler = Handler(Looper.getMainLooper())
    private val loading = AtomicBoolean(false)

    @Volatile
    private var appContext: Context? = null

    // Last state we acted on, so a second monitor's copy is ignored.
    private var lastState: CallStateMonitor.State? = null

    private val freeTask = Runnable {
        val ctx = appContext ?: return@Runnable
        if (CallSession.state != CallStateMonitor.State.IDLE) return@Runnable
        Thread { freeModel(ctx, true) }.start()
    }

    /** Called on every call state change. Safe to call twice for the same state. */
    fun onCallState(context: Context, state: CallStateMonitor.State) {
        val ctx = context.applicationContext
        appContext = ctx

        if (state == lastState) {
            // The second monitor (or a repeat) reports the same state again.
            EventLog.add(TAG, "MODEL duplicate state ${state.name} ignored")
            return
        }
        lastState = state
        EventLog.add(TAG, "MODEL state -> ${state.name}")

        handler.removeCallbacks(freeTask)
        when (state) {
            CallStateMonitor.State.RINGING,
            CallStateMonitor.State.OFFHOOK -> ensureLoaded(ctx)

            CallStateMonitor.State.IDLE -> {
                EventLog.add(TAG, "MODEL free scheduled in ${FREE_DELAY_MS / 1000} s")
                handler.postDelayed(freeTask, FREE_DELAY_MS)
            }
        }
        // One "PIPE diag" line now, then every 5 s while the call is answered.
        LivePipeline.onCallState(ctx, state)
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
        lastState = null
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
        val engine = WhisperEngine.instance(ctx)

        if (engine.isLoaded) {
            EventLog.add(TAG, "MODEL already loaded")
            return
        }
        if (engine.isLoading) {
            EventLog.add(TAG, "MODEL load already running")
            return
        }

        if (!modelFilePresent(ctx)) {
            EventLog.add(TAG, "MODEL missing: ${LivePipeline.modelFile}")
            LivePipeline.setStatus("Model missing")
            return
        }

        // One load at a time (the engine also guards itself).
        if (!loading.compareAndSet(false, true)) {
            EventLog.add(TAG, "MODEL load already starting")
            return
        }

        // Logged before the thread starts, so a slow or stuck load is visible.
        EventLog.add(TAG, "MODEL loading in background")
        Thread {
            try {
                val started = SystemClock.elapsedRealtime()
                val ok = WhisperEngine.instance(ctx).load(LivePipeline.modelFile)
                val seconds = (SystemClock.elapsedRealtime() - started) / 1000.0
                if (ok) {
                    val dir = ctx.getExternalFilesDir(null)
                    val sizeMb = if (dir == null) 0.0
                    else File(dir, LivePipeline.modelFile).length() / (1024.0 * 1024.0)
                    EventLog.add(
                        TAG,
                        String.format(
                            Locale.US,
                            "MODEL loaded in %.1f s size=%.1f MB",
                            seconds, sizeMb
                        )
                    )
                } else {
                    EventLog.add(TAG, "MODEL load failed")
                    LivePipeline.setStatus("Model missing")
                }
            } catch (t: Throwable) {
                EventLog.add(TAG, "MODEL load error: ${t.javaClass.name}: ${t.message}")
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
