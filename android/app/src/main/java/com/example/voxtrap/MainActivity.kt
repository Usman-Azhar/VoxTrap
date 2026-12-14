package com.example.voxtrap

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.voxtrap.ui.theme.VoxtrapTheme

/**
 * Day 1 test screen: shows what is set up on the phone, lets us do the
 * setup steps with one tap each, and runs the microphone gate test.
 */
class MainActivity : ComponentActivity() {

    // Bumped in onResume so the status block re-reads permissions and the role.
    private var refreshTick by mutableIntStateOf(0)

    // The monitor lives in the activity until the mic service takes over.
    private var callMonitor: CallStateMonitor? = null
    private var monitoring by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {        super.onCreate(savedInstanceState)
        ProtectionSettings.load(this)

        // A saved debug clip is only for one session. Delete leftovers at app start.
        GateRecorder.deleteDebugClipOnStart(this)

        enableEdgeToEdge()
        setContent {
            VoxtrapTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    TestScreen(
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
        if (!AccessibilityStatus.isEnabled(this)) {
            EventLog.add("STATE", "ACCESSIBILITY OFF - enable it first")
            PipelineState.status = "Accessibility OFF"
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

private fun permissionsWeNeed(): Array<String> =
    if (Build.VERSION.SDK_INT >= 33) {
        basePermissions + Manifest.permission.POST_NOTIFICATIONS
    } else {
        basePermissions
    }

private fun missingPermissions(context: Context): List<String> =
    permissionsWeNeed().filter {
        ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
    }

// Choices for the mic gate test.
private val audioSources = listOf(
    MicGateService.SOURCE_MIC,
    MicGateService.SOURCE_VOICE_RECOGNITION,
    MicGateService.SOURCE_UNPROCESSED,
    MicGateService.SOURCE_VOICE_COMMUNICATION
)

private val recordModes = listOf(
    MicGateService.MODE_AT_ANSWER to "At answer",
    MicGateService.MODE_ALWAYS to "Always (from before the call)"
)

@Composable
private fun TestScreen(
    tick: Int,
    monitoring: Boolean,
    callState: CallStateMonitor.State,
    serviceRunning: Boolean,
    onToggleMonitoring: () -> Unit,
    onStartProtection: (String, String) -> Unit,
    onStopProtection: () -> Unit,
    onRefreshRequested: () -> Unit
) {
    val context = LocalContext.current
    val roleManager = remember(context) { context.getSystemService(RoleManager::class.java) }

    // Debug-only controls. The flag is false in a release build.
    val debuggable = remember(context) {
        (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }

    // Re-read the phone state every time "tick" changes (activity resumed, dialog closed).
    val missing = remember(tick) { missingPermissions(context) }
    val roleHeld = remember(tick) {
        roleManager?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true
    }

    // Mic gate choices, kept while the screen is alive.
    // VOICE_RECOGNITION is the default for the accessibility test (chunk 4b).
    var selectedSource by remember { mutableStateOf(MicGateService.SOURCE_VOICE_RECOGNITION) }
    var selectedMode by remember { mutableStateOf(MicGateService.MODE_AT_ANSWER) }
    val handler = remember { Handler(Looper.getMainLooper()) }

    val gateVerdict = MicGateService.lastVerdict.value

    // Reads the live service instance. Recomposed when the screen resumes or
    // when a new log line arrives (the service logs on connect / disconnect).
    val accessibilityConnected = VoxAccessibilityService.instance != null

    // Settings check (chunk 4e): is the service switched on? Re-read on resume.
    val accessibilityEnabled = remember(tick) { AccessibilityStatus.isEnabled(context) }

    // Asks for several permissions at once and logs how it went.
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val grantedCount = result.count { it.value }
        EventLog.add("PERM", "permission dialog done: $grantedCount of ${result.size} granted")
        onRefreshRequested()
    }

    // Opens the system "which app should screen calls" dialog.
    val roleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val held = roleManager?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true
        EventLog.add("ROLE", "role dialog done: held=$held (result=${result.resultCode})")
        onRefreshRequested()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(text = "VoxTrap - Day 1 phone tests", fontSize = 20.sp)

        Spacer(Modifier.height(12.dp))

        ProtectionCard()

        Spacer(Modifier.height(12.dp))

        // ---- Status block (refreshed on resume) ----
        Text(
            text = if (missing.isEmpty()) {
                "Permissions: OK"
            } else {
                "Permissions: MISSING (" +
                    missing.joinToString(", ") { it.substringAfter("android.permission.") } + ")"
            },
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            text = "Call screening role: " + if (roleHeld) "HELD" else "NOT HELD",
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            text = "Android version: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})  " +
                "Device: ${Build.MANUFACTURER} ${Build.MODEL}",
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            text = "Call state: ${callState.name}",
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            text = "GATE verdict: $gateVerdict",
            style = MaterialTheme.typography.bodyMedium
        )
        // Red/green line from Settings.Secure, so it is right even before a connection.
        Text(
            text = if (accessibilityEnabled) {
                "Accessibility service enabled"
            } else {
                "Accessibility service DISABLED - call audio will be silent"
            },
            color = if (accessibilityEnabled) Color(0xFF2E7D32) else Color.Red,
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            text = "Accessibility service: " +
                if (accessibilityConnected) "CONNECTED" else "NOT CONNECTED",
            style = MaterialTheme.typography.bodyMedium
        )

        Spacer(Modifier.height(16.dp))

        // ---- Setup button 1: runtime permissions ----
        Button(
            onClick = {
                EventLog.add("PERM", "asking for permissions")
                permissionLauncher.launch(permissionsWeNeed())
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("1. Grant permissions")
        }

        Spacer(Modifier.height(8.dp))

        // ---- Setup button 2: call-screening role ----
        Button(
            onClick = {
                if (roleManager == null) {
                    EventLog.add("ROLE", "no RoleManager on this device")
                } else if (!roleManager.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) {
                    EventLog.add("ROLE", "call screening role not available on this device")
                } else if (roleManager.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)) {
                    EventLog.add("ROLE", "call screening role already held")
                } else {
                    EventLog.add("ROLE", "asking for call screening role")
                    roleLauncher.launch(
                        roleManager.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING)
                    )
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("2. Set VoxTrap as call-screening app")
        }

        Spacer(Modifier.height(8.dp))

        // ---- Setup button 3: call state monitoring (activity only) ----
        Button(
            onClick = onToggleMonitoring,
            enabled = !serviceRunning,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (monitoring) "Stop call monitoring" else "3. Start call monitoring")
        }

        Spacer(Modifier.height(16.dp))

        // ---- Mic gate: audio source ----
        Text(
            text = "Audio source",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        audioSources.forEach { source ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { selectedSource = source }
            ) {
                RadioButton(
                    selected = selectedSource == source,
                    onClick = { selectedSource = source }
                )
                Text(text = source, style = MaterialTheme.typography.bodyMedium)
            }
        }

        Spacer(Modifier.height(8.dp))

        // ---- Mic gate: when to record ----
        Text(
            text = "When to record",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        recordModes.forEach { (mode, label) ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { selectedMode = mode }
            ) {
                RadioButton(
                    selected = selectedMode == mode,
                    onClick = { selectedMode = mode }
                )
                Text(text = label, style = MaterialTheme.typography.bodyMedium)
            }
        }

        Spacer(Modifier.height(8.dp))

        // ---- Mic gate buttons ----
        Button(
            onClick = {
                handler.removeCallbacksAndMessages(null)
                onStartProtection(selectedSource, selectedMode)
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("4. Start protection (mic gate test)")
        }

        Spacer(Modifier.height(8.dp))

        Button(
            onClick = {
                handler.removeCallbacksAndMessages(null)
                onStopProtection()
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Stop protection")
        }

        Spacer(Modifier.height(8.dp))

        // Quick 5 second check without any call: talk to the phone and watch rms.
        Button(
            onClick = {
                handler.removeCallbacksAndMessages(null)
                onStartProtection(selectedSource, MicGateService.MODE_ALWAYS)
                handler.postDelayed({ onStopProtection() }, 5000)
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Mic self-test (5 s, no call needed)")
        }

        // ---- Accessibility capture test (chunk 4b, DEBUG ONLY) ----
        Spacer(Modifier.height(16.dp))

        Text(
            text = "Accessibility capture test (debug)",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(bottom = 4.dp)
        )

        Button(
            onClick = {
                EventLog.add("ACC", "opening accessibility settings")
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("4b-1. Open Accessibility settings")
        }

        Spacer(Modifier.height(8.dp))

        Button(
            onClick = {
                val service = VoxAccessibilityService.instance
                if (service == null) {
                    EventLog.add(
                        "ACC",
                        "service not connected - enable it in Settings > Accessibility > Installed apps > VoxTrap"
                    )
                } else {
                    service.startGate(selectedSource, selectedMode)
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("4b-2. Start gate test in accessibility service")
        }

        Spacer(Modifier.height(8.dp))

        Button(
            onClick = {
                val service = VoxAccessibilityService.instance
                if (service == null) {
                    EventLog.add("ACC", "service not connected - nothing to stop")
                } else {
                    service.stopGate()
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("4b-3. Stop accessibility gate")
        }

        // ---- Call control tests (chunk 5) ----
        Spacer(Modifier.height(16.dp))

        Text(
            text = "End call tests",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(bottom = 4.dp)
        )

        val armedSeconds = CallSession.uiAutoCut.value
        Text(
            text = "Auto-cut armed: " + if (armedSeconds > 0) "$armedSeconds s" else "not armed",
            style = MaterialTheme.typography.bodyMedium
        )

        Spacer(Modifier.height(8.dp))

        Button(
            onClick = { CallCutter.endCall(context, "manual button") },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("5a. End call NOW")
        }

        Spacer(Modifier.height(12.dp))

        Text(
            text = "5b. Arm auto-cut: end the next answered call N seconds after it is answered",
            style = MaterialTheme.typography.bodySmall
        )

        Spacer(Modifier.height(4.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(10, 20, 30).forEach { seconds ->
                Button(
                    onClick = { CallSession.setAutoCut(seconds) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("$seconds s")
                }
            }
        }

        // ---- Debug audio clip (debug builds only, chunk 4c) ----
        if (debuggable) {
            Spacer(Modifier.height(16.dp))

            Text(
                text = "Debug audio (debug builds only)",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            Text(
                text = "Saves the last recorded audio to app storage so we can listen to it. " +
                    "The file is deleted at every app start. Release builds never save audio.",
                style = MaterialTheme.typography.bodySmall
            )

            Spacer(Modifier.height(8.dp))

            Button(
                onClick = { GateRecorder.saveDebugClip(context) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Save last call clip (DEBUG)")
            }

            Spacer(Modifier.height(8.dp))

            Button(
                onClick = { GateRecorder.deleteDebugClip(context) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Delete debug clip")
            }

            RuleDebugPanel(context)
            WhisperDebugPanel(context)
            FakeTranscriptBox(context)
            PipelineSelfTestPanel(context)
        }

        // Later chunks add their own test buttons here.

        Spacer(Modifier.height(16.dp))

        // ---- Live log ----
        Button(
            onClick = { EventLog.lines.clear() },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Clear log")
        }

        Spacer(Modifier.height(8.dp))

        // Reading the lines here keeps the screen in sync with the log.
        val logLines = EventLog.lines
        val lastLine = logLines.lastOrNull()
        val listState = rememberLazyListState()

        // Scroll to the newest line whenever a new one arrives.
        LaunchedEffect(lastLine) {
            if (logLines.isNotEmpty()) {
                listState.animateScrollToItem(logLines.lastIndex)
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .height(350.dp)
        ) {
            items(logLines) { line ->
                Text(
                    text = line,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 14.sp
                )
            }
        }
    }
}
