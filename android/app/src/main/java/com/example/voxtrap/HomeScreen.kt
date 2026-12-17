package com.example.voxtrap

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

/**
 * Simple home screen. Protection itself is started by VoxAccessibilityService,
 * so this screen only shows status, setup steps and the auto-cut switch.
 */
@Composable
fun HomeScreen(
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

    // Debug-only controls. The flag is false in a release build.
    val debuggable = remember(context) {
        (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }

    // Re-read these every time "tick" changes (onResume, dialog closed).
    val missing = remember(tick) { missingPermissions(context) }
    val accessibilityEnabled = remember(tick) { AccessibilityStatus.isEnabled(context) }
    val accessibilityReady = remember(tick) { AccessibilityStatus.isReady(context) }
    val modelPresent = remember(tick) {
        val dir = context.getExternalFilesDir(null)
        dir != null && File(dir, LivePipeline.modelFile).isFile
    }
    val powerManager = remember(context) { context.getSystemService(PowerManager::class.java) }
    val batteryIgnored = remember(tick) {
        try {
            powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
        } catch (t: Throwable) {
            false
        }
    }

    var modelHint by remember { mutableStateOf<String?>(null) }
    var devOpen by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val grantedCount = result.count { it.value }
        EventLog.add("PERM", "permission dialog done: $grantedCount of ${result.size} granted")
        onRefreshRequested()
    }

    fun openSettings(intent: Intent) {
        try {
            context.startActivity(intent)
        } catch (t: Throwable) {
            EventLog.add("SET", "could not open settings: ${t.javaClass.simpleName}")
        }
    }

    fun askForMissingPermissions() {
        if (missing.isEmpty()) {
            EventLog.add("PERM", "all permissions already granted")
        } else {
            EventLog.add("PERM", "asking for missing permissions")
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    fun showModelHint() {
        val dir = context.getExternalFilesDir(null)?.absolutePath ?: "app files folder"
        modelHint = "Copy ${LivePipeline.modelFile} into $dir"
        EventLog.add("SET", "model missing: copy ${LivePipeline.modelFile} to $dir")
    }

    // Order of the checklist: permissions, accessibility, model, battery.
    val firstMissing = when {
        missing.isNotEmpty() ->
            "Grant app permissions: " +
                missing.joinToString(", ") { it.substringAfter("android.permission.") }
        !accessibilityReady -> if (accessibilityEnabled) {
            "Accessibility is on but not connected. Turn it off and on again."
        } else {
            "Turn on the VoxTrap call listener"
        }
        !modelPresent -> "Add the speech model ${LivePipeline.modelFile}"
        else -> null
    }

    val fixFirstMissing: () -> Unit = {
        when {
            missing.isNotEmpty() -> askForMissingPermissions()
            !accessibilityReady ->
                openSettings(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            !modelPresent -> showModelHint()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(
            text = "VoxTrap",
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )

        Spacer(Modifier.height(12.dp))

        // ---- Big status card ----
        val inCall = callState != CallStateMonitor.State.IDLE
        val cardColor = when {
            inCall -> Color(0xFFF9A825) // amber
            firstMissing == null -> Color(0xFF2E7D32) // green
            else -> Color(0xFFC62828) // red
        }
        val textColor = if (inCall) Color.Black else Color.White

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = cardColor)
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                when {
                    inCall -> {
                        Text(
                            text = "Call in progress",
                            color = textColor,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "${PipelineState.level.name}  (score ${PipelineState.score})",
                            color = textColor,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(6.dp))
                        val labels = PipelineState.conceptLabels
                            .map { RuleEngine.CONCEPT_LABEL[it] ?: it }
                        if (labels.isEmpty()) {
                            Text(
                                text = "No warning signs",
                                color = textColor,
                                fontSize = 18.sp
                            )
                        } else {
                            labels.forEach { label ->
                                Text(
                                    text = "- $label",
                                    color = textColor,
                                    fontSize = 18.sp
                                )
                            }
                        }
                    }

                    firstMissing == null -> {
                        Text(
                            text = "Protected",
                            color = textColor,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    else -> {
                        Text(
                            text = "Setup needed",
                            color = textColor,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = firstMissing ?: "",
                            color = textColor,
                            fontSize = 18.sp
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(onClick = fixFirstMissing) {
                            Text("Fix")
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // ---- Setup checklist ----
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "Setup checklist",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))

                SetupRow(
                    ok = missing.isEmpty(),
                    title = "Permissions: Microphone, Phone state, Answer calls, Notifications",
                    onFix = { askForMissingPermissions() }
                )
                SetupRow(
                    ok = accessibilityReady,
                    title = if (accessibilityEnabled && !accessibilityReady) {
                        "Accessibility: enabled but not connected — turn it off and on again"
                    } else {
                        "Accessibility: VoxTrap call listener"
                    },
                    onFix = {
                        EventLog.add("ACC", "opening accessibility settings")
                        openSettings(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }
                )
                SetupRow(
                    ok = modelPresent,
                    title = "Speech model: ${LivePipeline.modelFile}",
                    onFix = {
                        if (modelPresent) {
                            EventLog.add("SET", "model already present")
                        } else {
                            showModelHint()
                        }
                    }
                )
                SetupRow(
                    ok = batteryIgnored,
                    title = "Battery: ignore optimization",
                    onFix = {
                        EventLog.add("SET", "opening battery optimization settings")
                        openSettings(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    }
                )

                val hint = modelHint
                if (hint != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // ---- One auto-cut switch, saved as one boolean ----
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Cut scam calls automatically",
                fontSize = 20.sp,
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = PipelineState.autoCut,
                onCheckedChange = {
                    PipelineState.autoCut = it
                    ProtectionSettings.saveAutoCut(context, it)
                }
            )
        }

        Spacer(Modifier.height(8.dp))

        // ---- Last call line, memory only ----
        Text(
            text = PipelineState.lastCallLine,
            fontSize = 18.sp
        )

        if (debuggable) {
            Spacer(Modifier.height(16.dp))

            Button(
                onClick = {
                    LivePipeline.submitText(
                        context,
                        "Main bank se bol raha hoon, apna OTP bata dein, foran"
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Test with a sample scam sentence")
            }

            Spacer(Modifier.height(16.dp))

            // Collapsed by default. Tap the title to expand.
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { devOpen = !devOpen }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    Text(
                        text = "Developer tools",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (devOpen) "Hide" else "Show",
                        fontSize = 16.sp
                    )
                }
            }

            if (devOpen) {
                Spacer(Modifier.height(8.dp))
                DeveloperToolsPanel(
                    tick = tick,
                    monitoring = monitoring,
                    callState = callState,
                    serviceRunning = serviceRunning,
                    onToggleMonitoring = onToggleMonitoring,
                    onStartProtection = onStartProtection,
                    onStopProtection = onStopProtection,
                    onRefreshRequested = onRefreshRequested
                )
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SetupRow(
    ok: Boolean,
    title: String,
    onFix: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
    ) {
        Text(
            text = if (ok) "✓" else "✗",
            color = if (ok) Color(0xFF2E7D32) else Color(0xFFC62828),
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = title,
            fontSize = 17.sp,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(8.dp))
        Button(onClick = onFix) {
            Text("Fix")
        }
    }
}
