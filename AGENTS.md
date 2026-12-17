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
2. NEVER write audio or transcripts to disk. The only allowed file write is the existing debug clip in GateRecorder (debuggable builds only, button press). No Room, DataStore, cache files.
   SharedPreferences is allowed for the single boolean auto_cut setting only.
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