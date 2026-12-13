# VoxTrap — Handoff context for a new chat (as of 12 Dec 2026, ~23:45 PKT)

Paste this whole file at the start of the new chat, attach the updated zip, and also attach `VoxTrap_Plan_v2.md` (it holds the OpenCode prompts for Chunks 7, 8 and 9).

## 0. How I (the user) want you to work
- Act as a senior software engineer and prompt engineer. Be realistic. Say what is actually done, what is actually left, and what to do next.
- Use easy English, short specific points, numbered steps, exact commands. No long paragraphs.
- I use OpenCode (DeepSeek model) to edit the code. Give me prompts to paste into OpenCode, one chunk at a time. Each prompt ends with: "files-changed, Assumptions, How to test". Put prompts in ~~~ blocks.
- I use Android Studio, Windows, PowerShell. I build and test on the real phone. I have very little time left (the real deadline was never stated, assume hours not days).
- When something is not verified, say so. Do not claim success before I run a test and send results.

## 1. Project
- VoxTrap: on-device Android app that listens to a phone call, converts Urdu speech to text, scores it with rules, and automatically ends the call if it looks like an OTP/payment scam. Course CY321 Secure Software Design (Dr. Zubair Ahmad).
- Team: Warda Gul (Part 1 call interception), Fatima Ali (Part 2 audio + STT), Usman Azhar = me (Part 3 classifier), Muhammad Abdullah (Part 4 self-defense, rooted testing).
- Demo idea: spare phone (the victim phone) with a SIM receives a real call from a second phone. Victim phone is on SPEAKER. App listens through the mic, detects scam words, ends the call. Scope is only "automatically cut the call".
- Scope decision: classifier focuses on Roman Urdu (documented deviation from the PRD). The rules also handle Urdu script, which is what Whisper `-l ur` outputs.
- Project docs live in the Claude Project "VOxTrap": `VoxTrap_PRD_Detailed.md`, `VoxTrap_Usman_Roadmap.md` (its progress log is stale), `claude/VoxTrap_Day1_OpenCode_Prompts.md`, `claude/VoxTrap_Plan_v2.md`.

## 2. Repo and tools
- Folder: `C:\My_Files\Work\Projects\VoxTrap\VoxTrap` (git repo). Contents: `android/` (Android Studio project, package com.example.voxtrap, minSdk 29, Compose, Kotlin), `rules/` (rules.json, rules.csv), `scripts/` (test_whisper.py, live_pipeline.py, stt/run_tests.ps1, stt/score_outputs.py), `results/`, `wisper/` (note spelling; contains whisper-cli.exe + ggml models: base, medium, large-v3-turbo; NOT present: small-q5_1, roman-small), `clips/`, `docs/`, `data/` (confidential dataset, git-ignored, never to be read by OpenCode), `AGENTS.md` (rules for OpenCode: no INTERNET permission, no audio/transcripts to disk, no new permissions/deps unless a chunk says so, do not change Gradle versions).
- Origin: two zips were merged: `main` (Python pipeline) and a teammate branch (Android skeleton). The branch's Android skeleton was only a hello-world app plus a call-screening service that was not registered in the manifest.
- PowerShell needs `Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass` before running `.ps1` scripts.
- Phone: Infinix X6816C, Android 11 (API 30), with SIM, USB debugging on, used for all tests. A fresh spare phone, so root/experiments are acceptable.

## 3. Python prototype (laptop) — done
- Pipeline: microphone -> whisper.cpp (`whisper-cli`, `-l ur`) -> 77 regex rules -> score.
- Scoring (scripts/test_whisper.py): normalize text (NFKC, lowercase, Urdu char mapping, `o.t.p`->`otp`, roman token map), sum rule weights per concept, positive concepts capped at +4, PROTECTIVE floored at -4. Levels: total < 2 SAFE, 2-3 SUSPICIOUS, >= 4 SCAM.
- My tests: "Tum jaldi se mujhe OTP batao" scores exactly 4 (SCAM, no margin). "wo number jo abhi aya hai wo bta do" scores 0 (evasion). English OTP sentence only scores 2. Protective sentence ("hum kabhi aap se otp nahi mangte") scores -1.
- No accuracy/FPR/FNR evaluation script exists in the repo, no evasion log. The dataset is in `data/` (not in repo).
- Earlier STT timings on the original 3 clips (laptop CPU): base RTF 0.22-0.36 (poor Urdu), roman-small 0.78-1.46, small-q5_1 0.84-1.81.

## 4. Android app — what is built and VERIFIED on the real phone
- Call screening service sees the incoming ring; call state tracking RINGING / OFFHOOK / IDLE with call length.
- Permissions and call-screening role flow. No INTERNET permission. Nothing is written to disk by the product code.
- Foreground microphone service with `GateRecorder` (16 kHz mono PCM16, 0.5 s blocks, logs rms, peak, silenced flag, audio mode, speaker state, in-memory 10 s ring buffer wiped on stop).
- Chunk 5 (VERIFIED by me): `CallCutter` ends a real call with `TelecomManager.endCall()` (needs ANSWER_PHONE_CALLS); the "End call now" button and the auto-cut timers both work. A `Verdict` enum and `VerdictHandler` stub exist (SCAM -> endCall) but nothing feeds them yet.
- Chunk 4b: a minimal `VoxAccessibilityService` (no event handling, canRetrieveWindowContent=false).
- Chunk 4c: debug-only "save last call clip" button (60 s in-memory buffer, writes filesDir/debug_call.wav only in debuggable builds).
- Chunk 4d: extra diagnostic fields in log lines. Chunk 4e: accessibility guard (red/green status line, blocks Start if the service is off, defaults to VOICE_RECOGNITION).
- Current permissions: READ_PHONE_STATE, ANSWER_PHONE_CALLS, RECORD_AUDIO, FOREGROUND_SERVICE, FOREGROUND_SERVICE_MICROPHONE, POST_NOTIFICATIONS, plus the service bindings. The PRD claim "only the call screening permission" is no longer true and must be corrected honestly in the report.

## 5. THE KEY FINDING (use in the report)
- Android 11 silences a normal app's mic during a real call. With source MIC: always `rms=0.0000`, `silenced=true`, `audioMode=MODE_IN_CALL`, 80 of 80 blocks over a 40 s call. "Always" mode (start recording before the call) was also silenced. No-call control test gave normal levels (rms 0.004-0.010).
- With `VOICE_RECOGNITION` + speakerphone it worked once: 44 blocks, silenced=false, maxRms 0.0456, peak 0.172. Then it stopped working after the accessibility service was removed/disabled. Re-enabling the accessibility service in Settings made it work again. So: the app needs an ENABLED accessibility service to hear call audio on this phone. The earlier report claim "no accessibility service needed" was wrong (it had never been tested with the service OFF).
- This matches Android's audio-sharing docs (accessibility services may capture during a voice call; ordinary apps are not listed). It is a single-phone finding (Infinix, Android 11). Open-source call recorders use the same trick; the source of the caller's voice is the speaker sound entering the mic.
- Consequences for the report: threat-model note (accessibility is a powerful permission; ours reads nothing), PRD permission claim changes, demo needs the service ON and battery set to unrestricted, and reinstalling the app from Android Studio can switch the service off. Pre-demo checklist: green status line, VoxTrap ON in Settings > Accessibility, speaker on, volume max, do not reinstall afterwards.

## 6. Other verified facts
- Vosk has no Urdu model (checked the official list), so whisper.cpp is the STT choice.
- Fallback path if on-phone STT fails: laptop listens with the Python pipeline and hangs up the phone with `adb shell input keyevent KEYCODE_ENDCALL` (found on a how-to page, not yet tested on this phone). Would need a `--hangup` / `--dry-run` option added to scripts/live_pipeline.py.
- Rooting (Abdullah's Part 4) is acceptable as a research track but is NOT needed now; do not start it unless the accessibility route fails.

## 7. Unresolved problem
- The debug clips pulled to the laptop could not be played and Whisper reported "failed to read audio file". Sizes: clip1 1,093,604 B; clip2 601,152; clip3 534,972; clip4 439,678 (14-34 s). I tried to export via adb; I heard only noise after a rebuild. Cause not found (could be the Windows pull corrupting bytes, or a WAV-writer bug on longer clips; the WAV header check was never run). Decision: stop exporting audio; validate audio quality ON THE PHONE with Chunk 8. If time allows, someone could review `GateRecorder.kt` WAV writer in the zip.
- Whisper runs on the laptop clips in 1.5 s with medium/large-v3-turbo only because it failed instantly. Ignore those timings.

## 8. Plan from here (see VoxTrap_Plan_v2.md for the prompts)
Done: Chunk 1-5, 4b-4e. Next, in order:
1. Chunk 6 (Python test sentences `rules/test_vectors.json`) then Chunk 7 (rules engine in Kotlin, goal `PARITY: 50/50 OK`) on git branch `rules`. Status of Chunks 6 and 7: not confirmed run.
2. Manual setup for Chunk 8: install NDK (Side by side) + CMake in Android Studio; check `adb shell getprop ro.product.cpu.abilist` (the phone may be 32-bit, so abiFilters include arm64-v8a and armeabi-v7a); clone whisper.cpp into `android/third_party/whisper.cpp` and delete its `.git`; push `ggml-base.bin` (later `ggml-small-q5_1.bin`) to `/sdcard/Android/data/com.example.voxtrap/files/`.
3. Chunk 8: whisper.cpp via NDK/JNI, debug button "Transcribe last 10 s" shows text + RTF in the log. Branch `whisper`. Test outside a call first, then in a real call on speaker. Gate: readable text with base or small-q5_1 and RTF under about 1.5. If not, switch to the laptop fallback.
4. Chunk 9: LivePipeline (6 s chunks with 1 s overlap, one worker, rolling 30 s window, RuleEngine, once-per-call cut via VerdictHandler/CallCutter, SUSPICIOUS notification, a status card SAFE/SUSPICIOUS/SCAM, auto-cut switch default OFF, no transcript text in release builds).
5. Rehearsals (3 scam calls, 3 normal calls, log score and latency), then evidence: manifest audit, no-INTERNET check, no-disk check, PCAPdroid zero-packet capture, accuracy/FPR/FNR on held-out data, evasion log, threat model, honest limitations (one phone, Urdu accuracy, accessibility dependency, laptop = testbed if used).
6. Report items: Roman-Urdu scope decision, accessibility finding, PRD permission change, phone-specific result.

## 9. Open questions
- Real deadline (never stated). Whether Chunks 6 and 7 were run. Phone RAM and CPU ABI. Whether the small-q5_1 / roman-small models are available on the laptop (only base, medium, large-v3-turbo are in `wisper/`).

## 10. First thing to do in the new chat
Review the attached updated zip: check `GateRecorder.kt` (WAV writer, ring buffer), the accessibility service config and manifest, `CallCutter`, and confirm there is no INTERNET permission and no disk writes outside the debug-clip code. Then tell me exactly what to do next (Chunk 6/7, manual setup, then Chunk 8).