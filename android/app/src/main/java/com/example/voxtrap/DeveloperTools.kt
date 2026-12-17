package com.example.voxtrap

import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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

/**
 * Everything that existed on the old test screen, now shown only inside the
 * collapsed "Developer tools" section of a debuggable build.
 */
@Composable
fun DeveloperToolsPanel(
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

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(text = "Phone tests (debug)", fontSize = 20.sp)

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
