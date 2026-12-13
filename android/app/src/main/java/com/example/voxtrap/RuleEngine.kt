package com.example.voxtrap

import android.content.Context
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale
import java.util.regex.Pattern

/** One rule that matched, kept in rules.json order. */
data class Hit(
    val id: String,
    val concept: String,
    val weight: Int,
    val snippet: String
)

/** What the rules think about one piece of text. */
data class RuleResult(
    val score: Int,
    val level: Verdict,
    val hits: List<Hit>
)

/**
 * On-phone rules engine. This is the same logic as scripts/test_whisper.py:
 * normalize(), then score_text() with the same per-concept caps and the same
 * level limits. The rules and the token map come from assets/rules.json.
 *
 * Compiled patterns are immutable, so score() is safe to call from any thread.
 * load() reads the asset once; later calls return at once.
 */
object RuleEngine {

    /** Concept -> plain-English label for the screen and the log. */
    val CONCEPT_LABEL: Map<String, String> = mapOf(
        "SENSITIVE_INFO" to "asks for sensitive info",
        "PAYMENT_DEMAND" to "demands money",
        "IMPERSONATION" to "claims to be bank/authority",
        "THREAT" to "threat / account blocking",
        "URGENCY" to "pressure / urgency",
        "LURE" to "prize / offer lure",
        "PRETEXT" to "verification pretext",
        "LINK_REMOTE" to "link / app request",
        "SECRECY" to "asks you to keep it secret",
        "FAMILY_EMERGENCY" to "family-emergency money request",
        "PROTECTIVE" to "protective warning"
    )

    private const val RULES_ASSET = "rules.json"

    // Same numbers as test_whisper.py.
    private const val SAFE_BELOW = 2
    private const val SCAM_FROM = 4
    private const val POS_CAP = 4
    private const val NEG_FLOOR = -4
    private const val SNIPPET_MAX = 45

    // Android does NOT support Pattern.UNICODE_CHARACTER_CLASS: passing that
    // flag throws "IllegalArgumentException: Unsupported flags: 256" and kills
    // the app at class load. So the Python Unicode classes are written out here:
    // Python's \w is "letter or number or underscore" ([\p{L}\p{N}_]) and
    // Python's \d is a decimal digit (\p{Nd}). Android's regex understands
    // \p{...} without any flag, and its \s and \p{Nd} are already Unicode-wide.
    private const val WORD_CHAR = "[\\p{L}\\p{N}_]"      // Python \w
    private const val NON_WORD_CHAR = "[^\\p{L}\\p{N}_]" // Python \W

    private val DIACRITICS =
        Pattern.compile("[\u064B-\u065F\u0670\u0640\u200C\u200D\u200E\u200F]")

    // \b at each end becomes a lookaround on the Python word class.
    private val DOTTED_OTP = Pattern.compile(
        "(?<!$WORD_CHAR)o$NON_WORD_CHAR{0,2}t$NON_WORD_CHAR{0,2}p(?!$WORD_CHAR)"
    )
    private val DOTTED_CNIC = Pattern.compile(
        "(?<!$WORD_CHAR)c$NON_WORD_CHAR{0,2}n$NON_WORD_CHAR{0,2}i" +
            "$NON_WORD_CHAR{0,2}c(?!$WORD_CHAR)"
    )

    // Python: (?<=\d),(?=\d{3})
    private val THOUSANDS = Pattern.compile("(?<=\\p{Nd}),(?=\\p{Nd}{3})")

    // Python: [^\w\s]|_
    private val NON_WORD = Pattern.compile("[^\\p{L}\\p{N}\\s]|_")

    private val WHITESPACE = Pattern.compile("\\s+")

    /** One entry from rules.json with its regex already compiled. */
    private class Rule(
        val id: String,
        val concept: String,
        val weight: Int,
        val pattern: Pattern
    )

    // Set once by load() and read by score(). Volatile keeps the handover safe
    // when the first load happens on the main thread and scoring runs on a worker.
    @Volatile
    private var rules: List<Rule>? = null

    @Volatile
    private var tokenMap: Map<String, String> = emptyMap()

    /** True once the asset has been read without a fatal error. */
    fun isLoaded(): Boolean = rules != null

    /**
     * Read assets/rules.json. Idempotent: the second call does nothing.
     * A regex that does not compile is logged and skipped, never thrown.
     */
    fun load(context: Context) {
        if (rules != null) return
        synchronized(this) {
            if (rules != null) return

            val json = try {
                context.assets.open(RULES_ASSET)
                    .bufferedReader(Charsets.UTF_8)
                    .use { it.readText() }
            } catch (e: Exception) {
                EventLog.add("RULES", "rules asset missing: ${e.javaClass.simpleName}")
                return
            }

            try {
                val root = JSONObject(json)
                val entries = root.getJSONArray("entries")

                val loaded = ArrayList<Rule>(entries.length())
                for (i in 0 until entries.length()) {
                    val entry = entries.getJSONObject(i)
                    val id = entry.getString("id")
                    val pattern = try {
                        // No flags: Android rejects UNICODE_CHARACTER_CLASS (256).
                        Pattern.compile(entry.getString("regex"))
                    } catch (e: Exception) {
                        EventLog.add("RULES", "regex failed: $id ${e.message}")
                        continue
                    }
                    loaded.add(
                        Rule(
                            id = id,
                            concept = entry.getString("concept"),
                            weight = entry.getInt("weight"),
                            pattern = pattern
                        )
                    )
                }

                val map = HashMap<String, String>()
                val tokens = root.getJSONObject("meta")
                    .getJSONObject("normalizer")
                    .getJSONObject("roman_token_map")
                for (key in tokens.keys()) {
                    map[key] = tokens.getString(key)
                }

                tokenMap = map
                rules = loaded
                EventLog.add("RULES", "rules loaded: ${loaded.size} of ${entries.length()}")
            } catch (e: Exception) {
                EventLog.add(
                    "RULES",
                    "rules.json parse failed: ${e.javaClass.simpleName} ${e.message}"
                )
            }
        }
    }

    /**
     * Normalize the text exactly like Python normalize():
     * NFKC + lowercase, drop diacritics, unify Urdu letters and digits,
     * repair "o.t.p" / "c.n.i.c", drop thousands commas, punctuation -> space,
     * then map Roman spelling variants through roman_token_map.
     */
    fun normalize(text: String): String {
        val map = tokenMap

        // a) Unicode NFKC, then lowercase with a fixed locale.
        var s = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT)

        // b) Drop diacritics, tatweel and zero-width / direction marks.
        s = DIACRITICS.matcher(s).replaceAll("")

        // c) Unify Urdu letter shapes, then Arabic/Urdu digits to ASCII.
        s = mapUrduCharacters(s)

        // d) "o.t.p" and "c.n.i.c" written with dots or spaces.
        s = DOTTED_OTP.matcher(s).replaceAll("otp")
        s = DOTTED_CNIC.matcher(s).replaceAll("cnic")

        // e) Thousands commas: 1,500 -> 1500.
        s = THOUSANDS.matcher(s).replaceAll("")

        // f) Every other punctuation mark and the underscore becomes a space.
        s = NON_WORD.matcher(s).replaceAll(" ")

        // g) Split on whitespace and map Roman variants to one spelling.
        val trimmed = s.trim()
        if (trimmed.isEmpty()) return ""
        val tokens = WHITESPACE.split(trimmed)
        return tokens.joinToString(" ") { map[it] ?: it }
    }

    /** Score one transcript. Same caps, same level limits, same hit order as Python. */
    fun score(text: String): RuleResult {
        val loaded = rules
        if (loaded == null) {
            EventLog.add("RULES", "score called before load()")
            return RuleResult(0, Verdict.SAFE, emptyList())
        }

        val normalized = normalize(text)
        val perConcept = HashMap<String, Int>()
        val hits = ArrayList<Hit>()

        // One find() per rule, like Python rx.search(); first match only.
        for (rule in loaded) {
            val matcher = rule.pattern.matcher(normalized)
            if (matcher.find()) {
                perConcept[rule.concept] = (perConcept[rule.concept] ?: 0) + rule.weight
                hits.add(
                    Hit(
                        id = rule.id,
                        concept = rule.concept,
                        weight = rule.weight,
                        snippet = matcher.group().take(SNIPPET_MAX)
                    )
                )
            }
        }

        var total = 0
        for ((concept, sum) in perConcept) {
            total += if (concept == "PROTECTIVE") maxOf(sum, NEG_FLOOR) else minOf(sum, POS_CAP)
        }

        val level = when {
            total < SAFE_BELOW -> Verdict.SAFE
            total < SCAM_FROM -> Verdict.SUSPICIOUS
            else -> Verdict.SCAM
        }

        return RuleResult(total, level, hits)
    }

    /** ي ى -> ی, ك -> ک, ه ۃ -> ہ, ؤ -> و, أ إ -> ا, plus Urdu/Arabic digits. */
    private fun mapUrduCharacters(s: String): String {
        val out = StringBuilder(s.length)
        for (c in s) {
            out.append(
                when (c) {
                    'ي', 'ى' -> 'ی'
                    'ك' -> 'ک'
                    'ه', 'ۃ' -> 'ہ'
                    'ؤ' -> 'و'
                    'أ', 'إ' -> 'ا'
                    in '\u0660'..'\u0669' -> '0' + (c - '\u0660')
                    in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')
                    else -> c
                }
            )
        }
        return out.toString()
    }
}
