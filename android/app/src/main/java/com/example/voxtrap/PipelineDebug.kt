package com.example.voxtrap

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * DEBUG ONLY (builds with FLAG_DEBUGGABLE).
 *
 * Runs the whole live pipeline without a call: the button makes 6 s of
 * synthetic audio in memory and sends it through the same queue, worker, model
 * check, speech to text, filters and rules as a real call chunk. The noise may
 * come back as empty or nonsense text, which is fine. The point is to show in
 * the log (tag PIPE) that the worker thread runs, the model loads and speech
 * to text finishes with a time. It never ends a call.
 */
@Composable
fun PipelineSelfTestPanel(context: Context) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Spacer(Modifier.height(16.dp))

        Text(
            text = "Pipeline self-test (debug)",
            style = MaterialTheme.typography.titleSmall
        )

        Spacer(Modifier.height(8.dp))

        Text(
            text = "Sends 6 s of made-up audio through the same queue, worker, model, " +
                "speech to text and rules as a real call chunk. It never cuts a call.",
            style = MaterialTheme.typography.bodySmall
        )

        Spacer(Modifier.height(8.dp))

        Button(
            onClick = { LivePipeline.runSelfTest(context) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Pipeline self-test")
        }
    }
}
