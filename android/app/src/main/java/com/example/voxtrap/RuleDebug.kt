package com.example.voxtrap

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/**
 * Debug-only panel for the rules engine (chunk 7).
 *
 * Type a sentence and read its score, or run the parity test that compares
 * RuleEngine with the 50 fixed vectors in assets/test_vectors.json. The vectors
 * asset only exists in a debug build, so release builds never show this panel.
 */
@Composable
fun RuleDebugPanel(context: Context) {
    var text by remember { mutableStateOf("Tum jaldi se mujhe OTP batao") }
    var summary by remember { mutableStateOf("not scored yet") }

    // Read the rules once before the first score.
    LaunchedEffect(Unit) { RuleEngine.load(context) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Spacer(Modifier.height(16.dp))

        Text(
            text = "Rules engine (debug)",
            style = MaterialTheme.typography.titleSmall
        )

        Spacer(Modifier.height(8.dp))

        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("Text to score") },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(8.dp))

        Button(
            onClick = {
                RuleEngine.load(context)
                val result = RuleEngine.score(text)
                val ids = result.hits.joinToString(",") { it.id }.ifEmpty { "none" }
                EventLog.add(
                    "RULES",
                    "score=${result.score} level=${result.level.name} hits=$ids"
                )
                summary = buildSummary(result)
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Score this text")
        }

        Spacer(Modifier.height(8.dp))

        Button(
            onClick = {
                RuleEngine.load(context)
                summary = runParity(context)
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Run parity test")
        }

        Spacer(Modifier.height(8.dp))

        Text(text = summary, style = MaterialTheme.typography.bodySmall)
    }
}

/** "score / level" plus one line per hit, using the concept labels. */
private fun buildSummary(result: RuleResult): String {
    val lines = ArrayList<String>()
    lines.add("score=${result.score} level=${result.level.name}")
    for (hit in result.hits) {
        val label = RuleEngine.CONCEPT_LABEL[hit.concept] ?: hit.concept
        lines.add("${hit.id} ($label, ${hit.weight}): ${hit.snippet}")
    }
    return lines.joinToString("\n")
}

/**
 * Compare every stored vector with the engine. Logs one line per mismatch and
 * a final "PARITY: N/M OK" line. Returns a short text for the screen.
 */
private fun runParity(context: Context): String {
    val json = try {
        context.assets.open("test_vectors.json")
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
    } catch (e: Exception) {
        EventLog.add("RULES", "PARITY: test_vectors.json missing (debug assets only)")
        return "no test vectors"
    }

    val cases = try {
        JSONObject(json).getJSONArray("cases")
    } catch (e: Exception) {
        EventLog.add("RULES", "PARITY: test_vectors.json is not valid JSON")
        return "bad test vectors"
    }

    var ok = 0
    val total = cases.length()

    for (i in 0 until total) {
        val case = cases.getJSONObject(i)
        val id = case.getString("id")
        val caseText = case.getString("text")
        var mismatch = false

        // 1) Normalized text.
        val normalized = RuleEngine.normalize(caseText)
        val expectedNormalized = case.getString("normalized")
        if (normalized != expectedNormalized) {
            EventLog.add(
                "RULES",
                "$id normalized expected=\"$expectedNormalized\" got=\"$normalized\""
            )
            mismatch = true
        }

        val result = RuleEngine.score(caseText)

        // 2) Score.
        val expectedScore = case.getInt("score")
        if (result.score != expectedScore) {
            EventLog.add("RULES", "$id score expected=$expectedScore got=${result.score}")
            mismatch = true
        }

        // 3) Level.
        val expectedLevel = case.getString("level")
        if (result.level.name != expectedLevel) {
            EventLog.add("RULES", "$id level expected=$expectedLevel got=${result.level.name}")
            mismatch = true
        }

        // 4) Rule ids, in order.
        val expectedIds = case.getJSONArray("rule_ids")
        val gotIds = result.hits.map { it.id }
        val idsMatch = expectedIds.length() == gotIds.size &&
            (0 until expectedIds.length()).all { expectedIds.getString(it) == gotIds[it] }
        if (!idsMatch) {
            val expected = (0 until expectedIds.length())
                .joinToString(",") { expectedIds.getString(it) }
            EventLog.add(
                "RULES",
                "$id rule_ids expected=[$expected] got=[${gotIds.joinToString(",")}]"
            )
            mismatch = true
        }

        if (!mismatch) ok++
    }

    EventLog.add("RULES", "PARITY: $ok/$total OK")
    return "parity: $ok/$total OK"
}
