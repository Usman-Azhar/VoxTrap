# VoxTrap — project context for the coding agent

VoxTrap is an Android app (Kotlin, Jetpack Compose) that detects OTP/payment scam calls on-device.
Demo target: a spare Android 11 phone (4 GB RAM) with a SIM. Another phone calls it. The test phone is on SPEAKERPHONE.
The app listens through the microphone, converts Urdu speech to text, scores it with rules, and ends the call if it looks like a scam.

## Folders
- python/laptop prototype: scripts/, rules/, results/ (DONE, do not change unless a chunk says so)
- android/: the Android Studio project (package com.example.voxtrap, minSdk 29, target phone = Android 11 / API 30)
- data/: confidential. NEVER read, list, copy or edit it.

## Hard rules (security is the point of this project)
1. NEVER add the INTERNET permission or any networking library. The app must have zero network access.
2. NEVER write audio or transcripts to disk (no File, FileOutputStream, MediaRecorder-to-file, SharedPreferences, Room, logs containing transcript text). In-memory only.
3. Do not add READ_CALL_LOG, READ_SMS, READ_CONTACTS or any permission that a chunk does not list.
4. Do not change Gradle/AGP/Kotlin/Compose versions. Do not add dependencies unless the chunk says so.
5. Do not touch Python files, rules/ or data/ unless the chunk says so.
6. Keep code simple and commented in plain English. No architecture frameworks (no Hilt, no Room, no coroutines libraries beyond what exists).
7. Only change what the chunk asks. If something is unclear, make the simplest choice and list it under "Assumptions" at the end of your answer.
8. You probably cannot build the app (no Android SDK). So double-check imports, API levels and syntax by reading your code again. Prefer APIs that exist on API 29-30.

## Finish every task with
- list of files created/changed/deleted
- "Assumptions" list
- "How to test" list (3-5 steps)