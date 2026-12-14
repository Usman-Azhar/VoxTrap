package com.example.voxtrap

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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

/** Status card for the top of the screen. Shows no transcript text. */
@Composable
fun ProtectionCard() {
    val appContext = LocalContext.current
    val level = PipelineState.level
    val color = when (level) {
        Verdict.SAFE -> Color(0xFF2E7D32)
        Verdict.SUSPICIOUS -> Color(0xFFF9A825)
        Verdict.SCAM -> Color(0xFFC62828)
    }
    val labels = PipelineState.conceptLabels

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Protection: ${PipelineState.status}",
                style = MaterialTheme.typography.titleSmall
            )

            Spacer(Modifier.height(8.dp))

            Text(
                text = "${level.name}  (score ${PipelineState.score})",
                color = color,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(Modifier.height(4.dp))

            if (labels.isEmpty()) {
                Text(
                    text = "No warning signs",
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                labels.forEach { label ->
                    Text(text = "- $label", style = MaterialTheme.typography.bodySmall)
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Auto-cut scam calls",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = PipelineState.autoCut,
                    onCheckedChange = {
                        PipelineState.autoCut = it
                        ProtectionSettings.saveAutoCut(appContext, it)
                    }
                )
            }
        }
    }
}

/** DEBUG ONLY: type a sentence and score it without audio or Whisper. */
@Composable
fun FakeTranscriptBox(context: Context) {
    var text by remember {
        mutableStateOf("Main bank se bol raha hoon, apna OTP bata dein, foran")
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Spacer(Modifier.height(16.dp))

        Text(
            text = "Fake transcript (debug)",
            style = MaterialTheme.typography.titleSmall
        )

        Spacer(Modifier.height(8.dp))

        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("Fake transcript") },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(8.dp))

        Button(
            onClick = { LivePipeline.submitText(context, text) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Fake transcript")
        }
    }
}