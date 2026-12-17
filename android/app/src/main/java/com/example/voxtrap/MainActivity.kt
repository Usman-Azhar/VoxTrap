package com.example.voxtrap

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.example.voxtrap.ui.theme.VoxtrapTheme

/**
 * Hosts the home screen. The accessibility service starts protection by
 * itself, so the home screen only shows status and setup steps.
 */
class MainActivity : ComponentActivity() {

    // Bumped in onResume so the status block re-reads permissions and the role.
    private var refreshTick by mutableIntStateOf(0)

    // The monitor lives in the activity until the mic service takes over.
    private var callMonitor: CallStateMonitor? = null
    private var monitoring by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ProtectionSettings.load(this)

        // A saved debug clip is only for one session. Delete leftovers at app start.
        GateRecorder.deleteDebugClipOnStart(this)

        enableEdgeToEdge()
        setContent {
            VoxtrapTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    HomeScreen(
                        tick = refreshTick,
                        monitoring = monitoring,
                        callState = CallSession.uiState.value,
                        serviceRunning = MicGateService.serviceRunning.value,
                        onToggleMonitoring = { toggleMonitoring() },
                        onStartProtection = { source, mode -> startProtection(source, mode) },
                        onStopProtection = { stopProtection() },
                        onRefreshRequested = { refreshTick++ }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        isResumed = true
        // Coming back to the screen (or back from a system dialog) refreshes the status.
        refreshTick++
    }

    override fun onPause() {
        isResumed = false
        super.onPause()
    }

    override fun onDestroy() {
        // Never leave the listener registered after the screen is gone.
        callMonitor?.stop()
        callMonitor = null
        super.onDestroy()
    }

    /** Start the activity monitor on first tap, stop it on the next tap. */
    private fun toggleMonitoring() {
        // While the service runs, it does the monitoring. Do not start a second one.
        if (MicGateService.serviceRunning.value) {
            EventLog.add("STATE", "call monitoring is handled by the service")
            return
        }

        val running = callMonitor

        if (running == null) {
            // The monitor checks this too, but we check here so the button label stays honest.
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE)
                != PackageManager.PERMISSION_GRANTED
            ) {
                EventLog.add("STATE", "READ_PHONE_STATE missing")
                return
            }

            val monitor = CallStateMonitor(applicationContext) { newState ->
                CallSession.update(newState)
            }
            monitor.start()
            callMonitor = monitor
            monitoring = true
            EventLog.add("STATE", "call monitoring started")
        } else {
            running.stop()
            callMonitor = null
            monitoring = false
            EventLog.add("STATE", "call monitoring stopped")
        }
    }

    /** Start the mic gate service. The activity monitor stops, the service takes over. */
    private fun startProtection(source: String, mode: String) {
        // The gate needs the accessibility service (test build only). Do not record without it.
        if (!AccessibilityStatus.isReady(this)) {
            if (AccessibilityStatus.isEnabled(this)) {
                EventLog.add("STATE", "ACCESSIBILITY ENABLED BUT NOT CONNECTED - turn it off and on")
                PipelineState.status = "Accessibility not connected"
            } else {
                EventLog.add("STATE", "ACCESSIBILITY OFF - enable it first")
                PipelineState.status = "Accessibility OFF"
            }
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }

        callMonitor?.stop()
        callMonitor = null
        monitoring = false

        val intent = Intent(this, MicGateService::class.java)
            .putExtra(MicGateService.EXTRA_SOURCE, source)
            .putExtra(MicGateService.EXTRA_MODE, mode)
        startForegroundService(intent)
        LivePipeline.startProtection(this)
    }

    private fun stopProtection() {
        stopService(Intent(this, MicGateService::class.java))
        VoxAccessibilityService.instance?.stopGate()
        LivePipeline.stopProtection()
    }

    companion object {
        /** True while this screen is resumed; the debug log lines read it. */
        @Volatile
        var isResumed = false
            private set
    }
}

// The runtime permissions we need. POST_NOTIFICATIONS does not exist before API 33.
private val basePermissions = arrayOf(
    Manifest.permission.RECORD_AUDIO,
    Manifest.permission.READ_PHONE_STATE,
    Manifest.permission.ANSWER_PHONE_CALLS
)

fun permissionsWeNeed(): Array<String> =
    if (Build.VERSION.SDK_INT >= 33) {
        basePermissions + Manifest.permission.POST_NOTIFICATIONS
    } else {
        basePermissions
    }

fun missingPermissions(context: Context): List<String> =
    permissionsWeNeed().filter {
        ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
    }
