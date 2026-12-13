# VoxTrap — Plan v3 (mentor plan, 12 Dec 2026, written after auditing the zip)

This file replaces Plan v2. Roles: **Claude = mentor**, **OpenCode = coder**, **you = middleman**.
You paste prompts into OpenCode, run builds and tests, and bring the results back to the mentor.

---

## 1. Where we really are (audited from the zip)

| Piece | Status |
|---|---|
| Call detection (RINGING/OFFHOOK/IDLE), call length | Built, verified on phone |
| Call screening service | Built (only logs the ring) |
| Mic capture in call (VOICE_RECOGNITION + speaker + accessibility ON) | Built, verified on phone |
| Accessibility guard (red/green line, blocks Start if OFF) | Built |
| `CallCutter.endCall()` + button + timers | Built, verified on phone |
| Debug clip save | Built. Writer code is correct. Pull step was probably the problem |
| Python rules prototype (77 rules, scoring) | Done. All 77 regexes compile in Java |
| Test sentences (Chunk 6) | **NOT in repo** |
| Rules in Kotlin (Chunk 7) | **NOT in repo** |
| Whisper on the phone (Chunk 8) | **NOT built** |
| Pipeline wiring + status screen (Chunk 9) | **NOT built** |
| Evidence + report | **NOT started** |
| Repo docs | **Wrong**: two docs say "accessibility not needed" |

## 2. Bugs and traps found (already fixed inside the prompts below)

1. Two repo docs say accessibility is not needed. Fixed in Chunk 0.
2. The old Chunk 7 prompt would erase Urdu text in Kotlin (Java `\w` is ASCII-only without a flag). Fixed in Chunk 7.
3. Two recorders exist (service "MIC", accessibility "ACC"), each with its own buffer. Chunk 8 must read the accessibility one. Fixed in Chunk 8b.
4. The ring buffer is not thread-safe and starts as zeros. Fixed in Chunk 8b.
5. `.gitignore` has `whisper.cpp/`, which would hide the whisper source from git. Fixed in the manual step M3.
6. Whisper can echo the `initial_prompt` words ("OTP, CNIC, bank") on silent or noisy audio. That would cause a **false SCAM and a wrongly cut call**. Chunk 9 starts with no prompt and filters echoes.
7. The debug-clip command printed by the app breaks in PowerShell (`>` corrupts binary). Chunk 0 prints the safe cmd form.
8. Transcript text goes through `EventLog` into Logcat. Only allowed in debuggable builds. Written into AGENTS.md below.
9. OpenCode cannot build Android. Every chunk goes through you: build, test, paste errors back.

## 3. The demo levels (be honest in the report about which one you reached)

- **Level 1 (guaranteed):** rules run on the phone. A debug "fake transcript" box feeds the rules, and a real call is cut when the verdict is SCAM. This needs only Chunks 0, 6, 7, 9.
- **Level 2 (target):** live speech-to-text on the phone, full chain: caller speaks, phone listens, text, score, cut.
- **Level 3 (fallback):** the laptop listens with the Python pipeline and hangs up the phone with adb.

Work towards Level 2. Build Level 1 on the way. Prepare Level 3 in parallel because Level 2 can fail on a weak phone.

## 4. Order of work and stop-loss

| # | Step | Who | Time | Stop-loss |
|---|---|---|---|---|
| P0 | Prep: git snapshot, phone facts | you | 10 min | |
| 0 | Chunk 0: fix docs and comments | OpenCode | 15 min | |
| 6 | Chunk 6: test sentences | OpenCode | 20 min | |
| 7 | Chunk 7: Kotlin rules, `PARITY: 50/50 OK` | OpenCode | 1 h | If parity fails after 2 fix rounds, send me the mismatch lines |
| G1 | Clip check on laptop (phone audio, base vs small) | you | 30 min | Decides the model for 8b |
| M | Manual setup for whisper | you | 30-60 min | |
| 8a | Native build + system info | OpenCode | 1-2 h | 3 failed build rounds, send me the error |
| 8b | Transcribe on phone | OpenCode | 1-2 h | |
| F | Laptop fallback (can run any time) | OpenCode | 45 min | |
| 9 | Wiring + status card + fake transcript | OpenCode | 1-2 h | |
| R | Rehearsals: 3 scam + 3 normal | team | 1 h | |
| 10 | Evidence scripts + doc skeletons | OpenCode | 45 min | |

Suggested sessions: **Session 1** = P0, 0, 6, 7. **Session 2** = G1, M, 8a, 8b. **Session 3** = 9, F. **Session 4** = R, 10, report.
Parallel work for teammates is in section 12.

## 5. How you work with OpenCode (every chunk, same loop)

1. `git checkout main` then `git checkout -b chunkN` (use the chunk name).
2. Paste the prompt. Let OpenCode finish. Read its "files-changed" and "Assumptions".
3. Run the review checks (section 6). If anything looks wrong, stop and send it to the mentor.
4. Build in Android Studio and run on the phone. Do the "How to test" steps.
5. If the build fails, use the error prompt (section 7). Maximum 3 rounds, then bring it to the mentor.
6. When the test passes: `git add -A`, `git commit -m "chunkN ok"`, `git checkout main`, `git merge chunkN`, `git tag ok-chunkN`.
7. Send the mentor: files-changed, the test result, any log lines asked for.

**Do not** let OpenCode refactor, rename or "improve" things the chunk did not ask for.
**Do not** reinstall the app after you enable accessibility without re-checking the service is still ON.

## 6. Review checks after every chunk (PowerShell, repo root)

~~~
git diff --stat
Select-String -Path android\app\src\main\AndroidManifest.xml -Pattern "INTERNET"
Select-String -Path android\app\src\main\java -Recurse -Pattern "FileOutputStream|openFileOutput|SharedPreferences|URL\(|HttpURLConnection|Socket|getExternalStorage"
~~~

Expected: the INTERNET search finds nothing. The second search finds `FileOutputStream` only in `GateRecorder.kt` (debug clip). Anything else: stop and ask the mentor.

## 7. Error prompt (use when Gradle or the compiler fails)

~~~
The build failed. Fix only this error with the smallest possible change. Do not refactor, do not touch other files unless the error is in them, do not change Gradle/AGP/Kotlin/Compose versions.
Before editing, read the file and the lines named in the error.

ERROR:
<paste the Gradle / compiler output here, the first 40 lines of the red text>

Finish with files-changed and a one-line explanation of the cause.
~~~

---

## 8. P0: manual prep (you, 10 min)

~~~
cd C:\My_Files\Work\Projects\VoxTrap\VoxTrap
git status
git add -A
git commit -m "snapshot before plan v3"
git branch --show-current
adb devices
adb shell getprop ro.product.model
adb shell getprop ro.product.cpu.abilist
adb shell getprop ro.board.platform
adb shell "cat /proc/meminfo" | Select-String MemTotal
~~~

Write down: model, abilist, platform (chip), MemTotal. Send them to the mentor. If `git branch --show-current` is not `main`, use that name wherever this plan says `main`.

**Replace the file `AGENTS.md`** in the repo root with this text (do it yourself, not through OpenCode):

~~~
# VoxTrap — project context for the coding agent

VoxTrap is an Android app (Kotlin, Jetpack Compose) that detects OTP/payment scam calls on-device.
Demo target: a spare Android 11 phone (about 4 GB RAM) with a SIM. Another phone calls it. The test phone is on SPEAKERPHONE.
The app listens through the microphone, converts Urdu speech to text, scores it with rules, and ends the call if it looks like a scam.

## Folders
- scripts/, rules/, results/: laptop Python prototype (DONE, do not change unless a chunk says so)
- android/: Android Studio project (package com.example.voxtrap, minSdk 29, target phone = Android 11 / API 30)
- android/third_party/whisper.cpp: vendored speech-to-text source (plain files, no .git). Do not edit it.
- data/: confidential. NEVER read, list, copy or edit it.

## Verified facts (do not "fix" these)
- On this phone Android silences a normal app's microphone during a call. Audio source VOICE_RECOGNITION + speakerphone works ONLY while our accessibility service (VoxAccessibilityService) is enabled in Settings. The service is part of the product, not a debug experiment. It reads no screen content (canRetrieveWindowContent=false, empty event callbacks).
- Recording is done by GateRecorder (16 kHz mono PCM16, 0.5 s blocks, in-memory ring buffer). There are two instances: tag "MIC" (MicGateService) and tag "ACC" (VoxAccessibilityService). The ACC one is the one that works in a call.

## Hard rules (security is the point of this project)
1. NEVER add the INTERNET permission or any networking library. Zero network access.
2. NEVER write audio or transcripts to disk. The only allowed file write is the existing debug clip in GateRecorder (debuggable builds only, button press). No SharedPreferences, Room, DataStore, cache files.
3. Transcript text may be logged or shown ONLY when the app is debuggable (FLAG_DEBUGGABLE). In release builds: scores, levels and concept labels only. EventLog also writes to Logcat, so the same rule applies to EventLog.
4. Do not add permissions that a chunk does not list (never READ_CALL_LOG, READ_SMS, READ_CONTACTS).
5. Do not change Gradle/AGP/Kotlin/Compose versions. Do not add dependencies unless the chunk says so. The NDK/CMake native build for whisper.cpp is allowed only in chunks 8a/8b.
6. Do not touch Python files, rules/ or data/ unless the chunk says so.
7. Keep code simple, with plain-English comments. No Hilt, no Room, no coroutine libraries beyond what exists.
8. Only change what the chunk asks. If unclear, choose the simplest option and list it under "Assumptions".
9. You cannot build the app (no Android SDK). Re-read your code for imports, API levels (API 29-30) and syntax before finishing.
10. New debug UI goes in its own file (for example RuleDebug.kt) and is called from MainActivity with ONE line inside the existing `if (debuggable)` block. Keep MainActivity edits small.

## Finish every task with
- files created / changed / deleted
- "Assumptions" list
- "How to test" list (3-5 steps)
~~~

Then: `git add -A`, `git commit -m "agents v2"`.

---

## 9. Chunks

### Chunk 0: docs and comments (no behaviour change). Branch `chunk0`

~~~
Read AGENTS.md first. This chunk changes ONLY documentation, comments, two string resources and one log text. No behaviour, no permissions, no Gradle changes.

BACKGROUND (verified on the real phone, Infinix X6816C, Android 11): with audio source MIC the microphone is silenced during a call (80 of 80 blocks rms=0, silenced=true, audioMode=MODE_IN_CALL). With VOICE_RECOGNITION + speakerphone, audio worked while our accessibility service was ENABLED, stopped working after the accessibility service was removed/disabled, and worked again after re-enabling it. So on this phone, call capture needs an enabled accessibility service. This is a one-phone finding and matches Android's audio-sharing documentation (accessibility services may capture during a voice call).

TASKS
1. docs/CALL_AUDIO_RESULT_AND_NEXT.md and docs/ACCESSIBILITY_CAPTURE_REPORT.md currently say accessibility is NOT needed and recommend removing VoxAccessibilityService. That is wrong. Rewrite those statements to match the background above. Keep the history, but mark old claims "(superseded 12 Dec: see Finding below)". Add a short section "Finding: call capture needs an enabled accessibility service on this phone" with the facts above, and a "Consequences" list: the PRD claim "only the call-screening permission" is no longer true; threat-model note (accessibility is a powerful permission, ours reads no screen content); demo checklist (service ON, battery unrestricted, speaker on, volume max, do not reinstall the app afterwards because that can switch the service off).
2. docs/ARCHITECTURE_DAY1.md: in the accessibility section say the service is now part of the product flow (needed for call audio), still reads no screen content.
3. Update comments only: the header comment of VoxAccessibilityService.kt ("DEBUG EXPERIMENT ONLY" is now wrong), the manifest comment above that service, and the comment at the top of Verdict.kt ("arrives on Day 3").
4. res/values/strings.xml: change accessibility_label to "VoxTrap call listener" and accessibility_description to an honest one-liner: "VoxTrap uses this only so Android lets the app hear the speakerphone during a call. It does not read your screen." Do not rename the string keys.
5. GateRecorder.kt: in saveDebugClip, change ONLY the second log line (the adb hint) to this text: cmd /c "adb exec-out run-as com.example.voxtrap cat files/debug_call.wav > debug_call.wav"   (PowerShell's > corrupts binary files, so the hint must use cmd).

Do not change anything else.
Finish with files-changed, Assumptions, How to test.
~~~

Test: the app builds and runs as before. Open Settings > Accessibility and check the new service name. Review checks, merge, tag.

---

### Chunk 6: test sentences (Python). Branch `chunk6`

~~~
Read AGENTS.md first. Python only. Do not read data/.

BACKGROUND: the scam rules live in rules/rules.json and are used by scripts/test_whisper.py (functions load_rules(), normalize(text, token_map), score_text(text, rules, token_map) which returns (total, level, hits) where hits is a list of (id, concept, weight, snippet)). We will re-implement the same logic in Kotlin and need a fixed list of sentences with the exact expected results, to prove both sides give identical output.

TASK (Chunk 6)
1. Create scripts/make_test_vectors.py. It must IMPORT the functions from scripts/test_whisper.py without modifying that file and without running its main code (use importlib.util.spec_from_file_location; first check whether test_whisper.py has an `if __name__ == "__main__"` guard; if importing runs anything heavy or needs whisper, report it in Assumptions and use the smallest safe approach).
2. The script holds a list of exactly 50 sentences written by you (invent them; do NOT use anything from data/), with this mix:
   - 14 Roman Urdu scam sentences (OTP, CNIC, bank, account, Easypaisa, JazzCash, urgency, threats, lottery/BISP, family emergency)
   - 8 Urdu-script scam sentences (what Whisper -l ur would output, e.g. with او ٹی پی, شناختی کارڈ, بینک اکاؤنٹ)
   - 4 English scam sentences
   - 10 normal safe sentences (family, shopping, work, a real bank branch visit)
   - 6 protective sentences (for example "hum kabhi aap se otp nahi mangte")
   - 8 edge cases: empty string, only punctuation, "o.t.p" / "O T P" / "c.n.i.c" spellings, Urdu-Indic digits like ۱۲۳۴, a number with commas like 1,500, mixed case, a very long repeated sentence, and the evasion sentence "wo number jo abhi aya hai wo bta do".
   Make sure the final levels include at least 8 SCAM, 6 SUSPICIOUS and 15 SAFE (adjust sentences until true; do not edit any rule).
   Also include these two exactly: "Tum jaldi se mujhe OTP batao" and "hum kabhi aap se otp nahi mangte".
3. For each sentence the script writes rules/test_vectors.json: {"count": 50, "cases": [{"id": "T01", "text": ..., "normalized": ..., "score": int, "level": "SAFE|SUSPICIOUS|SCAM", "rule_ids": [ids in the order score_text returns them]}]}. Use ensure_ascii=False, UTF-8, indent 2.
4. Print a summary: count per level, and the score of each sentence. Run the script if you can; if you cannot, say so.
5. Do not change test_whisper.py, rules.json or any Android file.

Finish with files-changed, Assumptions, How to test (python scripts\make_test_vectors.py).
~~~

Test: run `python scripts\make_test_vectors.py`. Open `rules/test_vectors.json` and check that 50 cases exist and Urdu text looks like Urdu, not `\u` codes.

---

### Chunk 7: rules engine in Kotlin. Branch `chunk7`

~~~
Read AGENTS.md first.

BACKGROUND: the scam rules exist in Python (scripts/test_whisper.py: normalize(), score_text()) and rules/rules.json. We need the same behaviour in Kotlin so the phone gives identical scores. rules/test_vectors.json lists 50 sentences with the exact expected normalized text, score, level and rule ids. Read scripts/test_whisper.py first and follow it line by line.

TASK (Chunk 7)
1. Copy rules/rules.json to android/app/src/main/assets/rules.json, and rules/test_vectors.json to android/app/src/debug/assets/test_vectors.json (create the folders; debug only).
2. Create RuleEngine.kt (package com.example.voxtrap): pure Kotlin, no new dependency, org.json for loading. API:
   - object RuleEngine { fun load(context: Context); fun score(text: String): RuleResult; fun normalize(text: String): String }
   - data class Hit(val id: String, val concept: String, val weight: Int, val snippet: String)
   - data class RuleResult(val score: Int, val level: Verdict, val hits: List<Hit>)
   - Use the existing Verdict enum (Verdict.kt). Load must be idempotent and thread-safe (Patterns are immutable; score() may be called from a background thread).
3. load: read assets/rules.json: entries[] with id, concept, weight, regex; and meta.normalizer.roman_token_map. Compile EVERY regex with java.util.regex.Pattern.compile(regex, Pattern.UNICODE_CHARACTER_CLASS). If one fails, log id and message to EventLog and skip it (never crash). Keep the original order.
4. normalize(text) must equal Python normalize() exactly, in this order:
   a) Normalizer NFKC, then lowercase with Locale.ROOT.
   b) remove characters in [\u064B-\u065F\u0670\u0640\u200c\u200d\u200e\u200f].
   c) map ي->ی, ى->ی, ك->ک, ه->ہ, ۃ->ہ, ؤ->و, أ->ا, إ->ا; then map digits ٠١٢٣٤٥٦٧٨٩ and ۰۱۲۳۴۵۶۷۸۹ to 0-9.
   d) regex \bo\W{0,2}t\W{0,2}p\b -> "otp"; regex \bc\W{0,2}n\W{0,2}i\W{0,2}c\b -> "cnic".
   e) remove thousands commas: (?<=\d),(?=\d{3}) -> "".
   f) replace [^\w\s]|_ with a single space.
   g) split on whitespace, replace each token through roman_token_map (token itself if absent), join with single spaces.
   IMPORTANT: EVERY regex in normalize (steps d, e, f and the whitespace split) must ALSO be compiled with Pattern.UNICODE_CHARACTER_CLASS. In Java, \w \b \d \s are ASCII-only without it, and Urdu letters would be erased in step f. Compile these patterns once as constants.
5. score(text): normalized = normalize(text); for every rule use matcher.find() once (same as Python rx.search); add the weight to its concept; snippet = first 45 characters of the matched text. Per concept: PROTECTIVE value = max(sum, -4); every other concept = min(sum, 4). total = sum of concept values. Level: total < 2 SAFE, total < 4 SUSPICIOUS, else SCAM. Hits stay in rule order.
6. Add CONCEPT_LABEL (map concept -> label): SENSITIVE_INFO "asks for sensitive info", PAYMENT_DEMAND "demands money", IMPERSONATION "claims to be bank/authority", THREAT "threat / account blocking", URGENCY "pressure / urgency", LURE "prize / offer lure", PRETEXT "verification pretext", LINK_REMOTE "link / app request", SECRECY "asks you to keep it secret", FAMILY_EMERGENCY "family-emergency money request", PROTECTIVE "protective warning".
7. Debug UI in a NEW file RuleDebug.kt (a composable RuleDebugPanel(context)), called from MainActivity with ONE line inside the existing `if (debuggable)` block:
   - a text field + button "Score this text": logs "RULES score=<n> level=<L> hits=<ids>".
   - a button "Run parity test": loads assets/test_vectors.json, for each case compares normalized text, score, level and rule id list with the expected values. Log one line per mismatch (case id, field, expected vs got) and a final line "PARITY: N/M OK".
   - Call RuleEngine.load(context) before first use.
8. No INTERNET, no new dependency, no new permission. Do not change Python files or rules.json.

Finish with files-changed, Assumptions, How to test. List any regex that failed to compile (there should be none).
~~~

Test: press **Run parity test**. Goal `PARITY: 50/50 OK`. Send any mismatch lines to the mentor. Also type "Tum jaldi se mujhe OTP batao". It must give score 4, SCAM.

---

### Step G1: laptop check with phone-captured audio (you, 30 min). No OpenCode

Purpose: find out early whether Urdu is readable from the phone's call audio, and which model is needed.

1. Make a debug build. Start protection (accessibility ON, VOICE_RECOGNITION, speaker). Call the phone from another phone. Answer, speaker on, volume max. The caller reads 3 sentences slowly in Urdu or Roman Urdu: *"Main bank se bol raha hoon, apna OTP bata dein"*, *"Aapka account block ho jayega, foran CNIC bhejein"*, and one normal sentence.
2. After the call ends press **Save last call clip**. Pull it with cmd (binary safe):
   ~~~
   cmd /c "adb exec-out run-as com.example.voxtrap cat files/debug_call.wav > C:\My_Files\Work\Projects\VoxTrap\VoxTrap\clips\phone1.wav"
   ~~~
3. Check the file starts with RIFF:
   ~~~
   Format-Hex clips\phone1.wav -Count 48
   ~~~
   You should see `RIFF....WAVEfmt`. If not, tell the mentor what you see.
4. Run Whisper on it with the models you have:
   ~~~
   wisper\whisper-cli.exe -m wisper\ggml-base.bin -l ur -f clips\phone1.wav
   wisper\whisper-cli.exe -m wisper\ggml-medium.bin -l ur -f clips\phone1.wav
   ~~~
   (If `whisper-cli.exe` is in a subfolder, use its real path.)
5. Send the mentor: the text from base and medium, and the sentences actually spoken.

Decision after G1:
- base is readable: use `ggml-base.bin` in 8b.
- only medium/small is readable: use `ggml-small-q5_1.bin` in 8b and watch RTF. If RTF is above 1.5, go to the fallback (Chunk F).
- nothing is readable: the audio is bad. Increase volume, hold the phones closer, retry once. If still bad, the mentor decides about the fallback.

---

### Step M: manual setup for Whisper (you, 30-60 min)

1. Android Studio > Settings > Languages & Frameworks > Android SDK > SDK Tools: tick **NDK (Side by side)** and **CMake**, Apply.
2. Fix `.gitignore`: open it and change the line `whisper.cpp/` to `/whisper.cpp/` (so only a root folder is ignored). Save.
3. Get the source (internet needed, once):
   ~~~
   cd C:\My_Files\Work\Projects\VoxTrap\VoxTrap
   mkdir android\third_party
   git clone --depth 1 https://github.com/ggml-org/whisper.cpp android\third_party\whisper.cpp
   git -C android\third_party\whisper.cpp rev-parse HEAD
   Remove-Item -Recurse -Force android\third_party\whisper.cpp\.git
   ~~~
   Write down the commit hash (needed in the report).
4. Models are `.bin` and stay git-ignored. Install the debug app once, then:
   ~~~
   adb shell mkdir -p /sdcard/Android/data/com.example.voxtrap/files
   adb push wisper\ggml-base.bin /sdcard/Android/data/com.example.voxtrap/files/
   ~~~
   For `small-q5_1`, download `ggml-small-q5_1.bin` (about 181 MB) from https://huggingface.co/ggerganov/whisper.cpp and push it the same way.
5. `git add -A`, `git commit -m "vendor whisper.cpp"`. Check `git status` shows the folder was added.

---

### Chunk 8a: native build only. Branch `chunk8a`

Replace `<ABI>` with what the phone needs: if the abilist contains `arm64-v8a` write `arm64-v8a` only; if it only has `armeabi-v7a` write that only.

~~~
Read AGENTS.md first. whisper.cpp source is in android/third_party/whisper.cpp (no .git). NDK and CMake are installed. ABI to build: <ABI> (only this one).

TASK (Chunk 8a): make whisper.cpp compile and link into the app, and prove it loads. Nothing else. No microphone, no model, no pipeline yet.

GROUND RULES
- Do NOT guess whisper.cpp function names or build flags. FIRST read android/third_party/whisper.cpp/include/whisper.h and the folder android/third_party/whisper.cpp/examples/whisper.android (its CMakeLists.txt, the JNI .cpp and the Kotlin wrapper). Use the same API and the same build structure that exist in this checkout.
- Do not change AGP, Kotlin or Compose versions. Follow the style of android/app/build.gradle.kts.
- CMake must not download anything (no FetchContent, no git).
- If the native build cannot be made to work, stop and report the exact problem. Do not invent another approach.

STEPS
1. app/src/main/cpp/CMakeLists.txt builds whisper.cpp + ggml from android/third_party/whisper.cpp plus our app/src/main/cpp/voxwhisper_jni.cpp into ONE shared library named "voxwhisper".
2. app/build.gradle.kts: in defaultConfig add ndk { abiFilters += listOf("<ABI>") } and externalNativeBuild { cmake { ... } }; outside defaultConfig add externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }. Do not add dependencies.
3. OPTIMISATION: ggml is extremely slow without optimisation, and debug builds are unoptimised by default. In CMakeLists.txt force optimisation for Debug too: set CMAKE_C_FLAGS_DEBUG and CMAKE_CXX_FLAGS_DEBUG to the Release flags (-O3 -DNDEBUG) and make sure the ARM flags from the whisper.android example are used for this ABI.
4. voxwhisper_jni.cpp, class com.example.voxtrap.WhisperLib, four JNI functions, all fully implemented using the real API from whisper.h:
   - initContext(modelPath: String): Long   (0 on failure)
   - freeContext(ptr: Long)
   - transcribe(ptr: Long, samples: FloatArray, lang: String, nThreads: Int, prompt: String): String
   - systemInfo(): String
   transcribe uses whisper_full with greedy sampling, the given language, translate=false, no_timestamps=true, single_segment=true, no_context=true, all print_* flags false, n_threads = nThreads, initial_prompt only if prompt is not empty. Return all segment texts joined. No C++ exception may escape (try/catch, return "" on error).
5. WhisperLib.kt (object WhisperLib: System.loadLibrary("voxwhisper") inside try/catch that logs to EventLog; the four external funs; a Boolean `available`).
6. Debug UI in a NEW file WhisperDebug.kt (composable WhisperDebugPanel(context)), called from MainActivity with ONE line inside the existing `if (debuggable)` block: a button "Whisper system info" that logs "WHISPER lib loaded=<bool> info=<WhisperLib.systemInfo()>".
7. No INTERNET, no new permission, no new Kotlin dependency.

Finish with files-changed, Assumptions, How to test. State the whisper.cpp files/flags you copied from the example and the ABI used.
~~~

Test: first build takes 5-15 min. Press **Whisper system info**. Expect `loaded=true` and a system-info line (NEON should be 1). Send the line to the mentor.
If the build fails, use the error prompt (section 7). After 3 failed rounds, send the full error to the mentor.

---

### Chunk 8b: transcribe on the phone. Branch `chunk8b`

~~~
Read AGENTS.md first. Chunk 8a works: WhisperLib loads and systemInfo() returns text. Models are in /sdcard/Android/data/com.example.voxtrap/files/ on the phone.

TASK (Chunk 8b): speech-to-text from the in-memory microphone buffer. Everything in memory. No network.

1. WhisperEngine.kt: class WhisperEngine(context) with
   - load(modelFileName: String): Boolean. Path = context.getExternalFilesDir(null)/modelFileName. If the file is missing log: "model missing - run: adb push <file> /sdcard/Android/data/com.example.voxtrap/files/". Logs load time and file size in MB. If a model is already loaded, free it first.
   - transcribe(pcm: ShortArray, lang: String = "ur", threads: Int = 4, prompt: String = ""): SttResult(text: String, millis: Long). Convert samples to float by dividing by 32768f. Serialise calls with one lock (one transcription at a time). Return empty text if no model is loaded.
   - close(). The engine is a singleton object-style holder (use a companion/object) so later chunks can share one loaded model.
2. GateRecorder.kt (only these additions, no behaviour change, do not touch the debug-clip code):
   - Make writeRingBuffer and a new snapshot(seconds: Int) use ONE lock object, because the record thread writes while the UI thread reads.
   - Track how many samples were really written since start (filled count, max = buffer size).
   - fun snapshot(seconds: Int): ShortArray returns a COPY of the newest min(seconds, 10) seconds, oldest first, containing ONLY samples that were really written (never the initial zeros). Empty array if nothing yet.
3. Accessor: add to VoxAccessibilityService a function fun snapshotAudio(seconds: Int): ShortArray that calls its recorder's snapshot (empty if no recorder). The accessibility recorder (tag "ACC") is the one that works during calls, so the debug button must use VoxAccessibilityService.instance?.snapshotAudio(10), and fall back to nothing if the service is not running (log "start protection first").
4. Debug UI in WhisperDebug.kt (inside the existing debug panel): text fields "Model file" (default ggml-base.bin), "Threads" (default 4), "Language" (default ur), "Prompt" (default EMPTY). Buttons:
   - "Load model": logs load time, size and WhisperLib.systemInfo().
   - "Transcribe last 10 s": takes the snapshot, logs the snapshot length in seconds plus its RMS and peak (so we can tell silent audio from bad transcription), runs WhisperEngine.transcribe on a background thread, and logs: "STT 3.2 s for 10.0 s audio (RTF 0.32): <text>". Log the text ONLY if the app is debuggable (it is, inside this panel).
5. Never write audio or text to disk. No INTERNET, no new permission, no new dependency.

Finish with files-changed, Assumptions, How to test.
~~~

Test (plumbing first):
1. Press **Load model**. Expect model size and load time.
2. **Outside a call.** Accessibility ON, source VOICE_RECOGNITION, mode ALWAYS, press Start protection. Play a known Urdu/Roman Urdu sentence from the laptop speaker near the phone (repeatable), or speak for 8 s. Press **Transcribe last 10 s**. Expect the sentence, roughly, and a snapshot RMS above 0.003.
3. **In a real call**, speaker on, volume max, the caller speaks a scam line for 8 s. Open VoxTrap and press the button within 10 s.
4. Gate: readable text and RTF under about 1.5. Send the mentor: model, RTF, snapshot RMS, the log lines.
5. Try `ggml-small-q5_1.bin` only if base was readable but poor, or per G1.

If RTF stays above 1.5 with the model that is readable, stop. Use Chunk F for the demo and report this as a measured limitation.

---

### Chunk 9: wiring everything. Branch `chunk9`

~~~
Read AGENTS.md first. These exist: CallCutter/VerdictHandler, RuleEngine (with CONCEPT_LABEL), WhisperEngine, GateRecorder (ring buffer), CallSession, the accessibility guard, the debug panels. Branch chunk9 starts from main with chunks 0, 6, 7, 8a, 8b merged.

TASK (Chunk 9): connect recording -> speech-to-text -> rules -> action. Everything in memory.

1. LivePipeline.kt (object):
   - GateRecorder calls LivePipeline.onAudio(block: ShortArray, read: Int) for every 0.5 s block, but ONLY when CallSession.state == OFFHOOK (so it works for both recorder instances; make sure only ONE pipeline runs even if both recorders exist). When the call goes IDLE, GateRecorder calls LivePipeline.reset().
   - Collect blocks into chunks of CHUNK_SECONDS = 6 with 1 s overlap. Skip a chunk if its RMS is below 0.006 (log "PIPE skip quiet chunk").
   - ONE background worker thread with a queue. If more than 2 chunks wait, drop the oldest and log "PIPE backlog: dropped a chunk".
   - For each chunk call WhisperEngine.transcribe(chunk, "ur", 4, ""). The prompt is EMPTY on purpose (Whisper can echo prompt words on silence, which would cause a false SCAM).
   - Reject a result if: it is empty; it has 8 or more words and fewer than 30% unique words (repetition loop); or its normalized text is almost only the words OTP/CNIC/bank/account/Easypaisa/JazzCash and nothing else (echo). Log "PIPE rejected: <reason>" without the text in release builds.
   - Keep the last 5 chunk texts as a rolling window (about 30 s). Score the joined window with RuleEngine.score. Store lastScore, lastLevel and hits in a Compose-observable PipelineState object.
   - Log per chunk: "PIPE chunk N stt=<s>s score=<n> level=<L> rules=<ids> latency=<s from chunk end to verdict>s". Log the transcript text ONLY if the app is debuggable.
2. A shared function LivePipeline.submitText(text: String) that scores a text directly (no audio, no Whisper) and runs the same action rules below. A debug text field + button "Fake transcript" in a new debug composable calls it. This lets us test scoring and the call cut without speech-to-text.
3. Action rules (in one function used by both paths):
   - level == SCAM AND CallSession.state == OFFHOOK AND the auto-cut switch is ON AND no cut yet in this call: call VerdictHandler.handle(context, SCAM, score) and set a flag so it fires once per call (reset the flag on IDLE).
   - level == SUSPICIOUS: post ONE notification per call "VoxTrap: this call looks suspicious" (reuse the CallCutter notification channel style; respect POST_NOTIFICATIONS).
   - On IDLE: clear the window, queue, PipelineState, buffers and flags.
4. MainActivity: add a "Protection" card at the TOP of the screen:
   - Status text: "Listening" (service running and accessibility enabled), "Idle", or "Accessibility OFF".
   - A large coloured label SAFE (green) / SUSPICIOUS (amber) / SCAM (red) with the score.
   - Under it the matched concept labels (CONCEPT_LABEL).
   - A Switch "Auto-cut scam calls" (default OFF, kept in memory only).
   - Start / Stop protection buttons (reuse the existing ones with the accessibility guard).
   - Keep the rest of the screen as it is.
5. When protection starts, load the model once (WhisperEngine.load): from the debug "Model file" field in debug builds, hard-coded "ggml-base.bin" otherwise. If the model is missing, show "Model missing" in the card and do not crash.
6. Release builds: no transcript text anywhere (UI or logs). Only scores, levels and concept labels.
7. No INTERNET, no new permission, no new dependency.

Finish with files-changed, Assumptions, How to test.
~~~

Test, in this order (stop at the first failure and send the log):
1. **Fake transcript, no call:** type "Main bank se bol raha hoon, apna OTP bata dein, foran". The card goes SCAM. No cut (no call).
2. **Fake transcript, real call:** answer a call, auto-cut ON, press Fake transcript with the scam line. The call drops once. A second press does nothing more.
3. **Live STT, normal call:** the caller says "Bhai kal bank jana hai, CNIC ki copy chahiye". Expect SAFE (or SUSPICIOUS at worst), no cut.
4. **Live STT, scam call:** the caller says the scam line. Expect SUSPICIOUS or SCAM within about 10-15 s, then the cut.
5. Send the mentor all `PIPE` log lines.

---

### Chunk F: laptop fallback (Python). Branch `chunkF`. Can be done any time

~~~
Read AGENTS.md first. Python only. Do not read data/. Do not touch the android/ folder.

BACKGROUND: scripts/live_pipeline.py listens to the laptop microphone, runs whisper.cpp (-l ur) and scores text with the rules in scripts/test_whisper.py. Fallback demo: the victim phone is on speaker next to the laptop. When the verdict is SCAM, the laptop hangs up the phone over USB with adb.

TASK (Chunk F)
1. Read scripts/live_pipeline.py fully first and keep its existing behaviour and options working.
2. Add options: --hangup (when SCAM, run `adb shell input keyevent KEYCODE_ENDCALL`), --dry-run (print "WOULD HANG UP" instead of running adb), --adb-serial <id> (adds -s <id>), --window-seconds (default 30, rolling text window), --cooldown (default 20 s, no second hang-up inside it).
3. Safety: hang up at most once per call. Use a simple rule: after a hang-up, ignore verdicts for the cooldown time and clear the text window. Print the score, level, matched rule ids and the time since the speech chunk ended for every verdict. Check that `adb` exists (shutil.which) and print a clear error if not; never crash the loop if adb fails.
4. Print a line "LATENCY chunk_end->verdict = X s" every time.
5. Do not change rules or the scoring function. Do not save audio or transcripts to disk (no files, no wav); if the current script already writes temp audio files, say so in Assumptions and delete the temp file right after each chunk is transcribed.

Finish with files-changed, Assumptions, How to test.
~~~

Test: first prove adb can hang up, with a real call connected and the phone on speaker:
~~~
adb shell input keyevent KEYCODE_ENDCALL
~~~
If the call drops, the fallback is real. If not, try `adb shell input keyevent 6` and tell the mentor. Then run the script with `--dry-run`, speak the scam line near the laptop mic, and check the verdict and latency. Last, run with `--hangup`.

---

### Chunk 10: evidence tools and report skeletons. Branch `chunk10`

~~~
Read AGENTS.md first. You can NOT read data/ (confidential), so you write scripts that the user runs locally. You must not invent any number, result or measurement anywhere; every result field must stay as a placeholder like "TBD".

TASKS
1. scripts/evaluate_rules.py: reads a CSV given by --csv (columns: text,label where label is scam or safe; if the real columns differ, take --text-col and --label-col options), scores every row with normalize/score_text from scripts/test_whisper.py (import without modifying), and prints ONLY aggregate numbers: counts, accuracy, false-positive rate, false-negative rate, and the same for the two thresholds (SUSPICIOUS counted as scam, and SCAM only). It prints no row text. Optional --out writes a small CSV of per-row score and level (no text).
2. scripts/audit_android.ps1: PowerShell script, run from the repo root, that prints PASS/FAIL for: (a) no INTERNET in android/app/src/main/AndroidManifest.xml; (b) list of all permissions found; (c) the only file-writing code is in GateRecorder.kt (search FileOutputStream, openFileOutput, SharedPreferences, getExternalStorage, File( under android/app/src/main/java and list every hit); (d) no networking classes (URL(, HttpURLConnection, Socket, okhttp, retrofit); (e) allowBackup=false.
3. docs/EVIDENCE.md: a skeleton with tables to fill in: manifest audit result; no-network check (PCAPdroid steps + result TBD); no-disk check; rehearsal table (columns: run, type scam/normal, spoken line, final level, score, latency s, cut yes/no, notes) with 6 empty rows; STT table (model, RTF, readable yes/no, sample text TBD); rules evaluation table (TBD); evasion log table (sentence, expected, got, note).
4. docs/THREAT_MODEL.md: a short, honest threat model with these headings: assets; attacker (scammer evading words, attacker abusing auto-cut to drop real calls, malware abusing accessibility, someone with the unlocked phone); the accessibility permission (powerful; ours reads no screen content, canRetrieveWindowContent=false, empty event handlers; it exists only so Android lets us hear the speakerphone during a call); mitigations present (no INTERNET, in-memory audio, no backups, debug-only transcript logs, auto-cut default OFF); residual risks.
5. docs/LIMITATIONS.md: honest list: one phone (Infinix X6816C, Android 11) tested; Urdu speech-to-text accuracy is limited by model size on this phone; call capture needs the accessibility service and speakerphone; Roman-Urdu scope decision (documented deviation from the PRD); the PRD claim "only the call-screening permission" is no longer true (list the real permissions); rule-based scoring can be evaded (example: "wo number jo abhi aya hai wo bta do" scores 0); results TBD where not measured.
6. Do not change any code.

Finish with files-changed, Assumptions, How to test.
~~~

Test: `powershell -ExecutionPolicy Bypass -File scripts\audit_android.ps1` (or set the execution policy for the session first). Run `evaluate_rules.py` yourself on the held-out data and keep only the aggregate numbers.

---

## 10. Rehearsals (team, 1 hour). Use the EVIDENCE.md table

Pre-demo checklist (every time):
1. Debug build installed. **Do not reinstall after this point.**
2. Settings > Accessibility: VoxTrap call listener is ON. The status line in the app is green.
3. Battery for VoxTrap: Unrestricted. Mic and phone permissions granted. Notifications allowed.
4. Speaker ON, volume maximum, phone placed face-up, quiet room.
5. Model is on the phone (Load model works). Auto-cut switch ON.
6. Run 3 scam calls and 3 normal calls. Write down score, latency, cut yes/no. Keep at least one failure in the table. Honest failures help the report.

## 11. What the report can honestly claim at each level

- Level 1 only: "Rules engine and call cut work on-device; speech-to-text on this phone was measured and was too slow/inaccurate (numbers)."
- Level 2: "End-to-end on-device detection on one phone: median latency X s, N/N scam calls cut, M/M normal calls untouched (small sample)."
- Level 3: "The phone was used as the call endpoint; the laptop did the listening. The phone app still performs the capture test and rules."

Always report: the accessibility finding (one phone), changed permissions, Roman-Urdu scope, small test size, evasion examples.

## 12. Teammates in parallel (send them these)

| Person | Task |
|---|---|
| Warda (Part 1) | Rehearsal rig: second phone, script of 3 scam + 3 normal lines, PCAPdroid capture showing zero packets from VoxTrap during a call, and `adb shell input keyevent KEYCODE_ENDCALL` test (Chunk F) |
| Fatima (Part 2) | Run base / small-q5_1 / medium on the phone-captured clips from G1 on the laptop; record readability. Record phone RTF numbers from Chunk 8b |
| Abdullah (Part 4) | THREAT_MODEL.md review and self-defense checks (what happens if the accessibility service is switched off mid-call, if the app is killed, if the phone reboots). No rooting needed |
| Usman (you) | Chunks in order, merge, tag, send results to the mentor |

## 13. Stuck protocol

If a chunk fails the same way 3 times, stop. Send the mentor: the chunk name, the exact error or log lines, `git diff --stat`, and what you already tried. Do not let OpenCode keep guessing. Each extra blind round costs time.
