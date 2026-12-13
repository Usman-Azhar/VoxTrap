# VoxTrap — Detailed Product Requirements Document
**On-Device Real-Time OTP & Payment Scam Call Detector**
CY321 – Secure Software Design | Dr. Zubair Ahmad

**Team:**
| Name | Reg. No. | Part Owned |
|---|---|---|
| Warda Gul | 2024663 | Part 1 — Access Control |
| Fatima Ali | 2024173 | Part 2 — No Leaks (Audio/STT) |
| Usman Azhar | 2024653 | Part 3 — Smart Detection (Classifier) |
| Muhammad Abdullah | 2024321 | Part 4 — Self-Defense (Runtime Security & Rooted Testing) |

---

## 1. Problem Statement
Scam calls trick victims into revealing OTPs or approving fraudulent mobile-wallet payments (Easypaisa/JazzCash). These attacks bypass carrier-level defenses (blacklists, caller ID) because scammers use previously unflagged or spoofed numbers. No existing tool analyzes call *content* in real time, on-device, in English/Urdu/Roman Urdu, to catch this attack pattern.

## 2. Goal
Build an Android app that listens to incoming call speech in real time, detects OTP/payment-scam language patterns, and warns or auto-rejects the call — introducing zero new security risk (no network transmission, minimal permissions, zero data retention).

## 3. Success Criteria
- Live or simulated call with a scripted scam line gets flagged/rejected in real time
- App requests only the Call Screening permission, verified via manifest audit
- Network monitoring shows zero outbound data during operation
- No audio/text persists after a call ends — verified via memory/storage inspection
- Detection tested against basic evasion attempts (misspelled OTP, code-switching)
- Working demo on at least one real device (rooted or unrooted)

## 4. Tech Stack
| Component | Choice |
|---|---|
| Platform | Android Studio, Kotlin |
| Min SDK | API 24 (Android 7.0) — required for CallScreeningService |
| Call interception | `CallScreeningService` API |
| Speech-to-text | Vosk (offline, Urdu-capable) |
| Classifier | Rule/keyword-based (v1), optional trained model (v2) |
| Storage | None persistent — in-memory only |
| Network monitor | PCAPdroid or Wireshark (for Part 2 verification) |
| Rooting tool | Magisk (for Part 4) |

## 5. Scope
**In scope:** content-level, single-device scam detection for voice calls.
**Out of scope:** SIM-box abuse, caller ID spoofing, iOS, full ML training pipeline.

---

## 6. Detailed Work Breakdown by Part

### PART 1 — Access Control (Call Interception)
**Owner: Warda Gul**

**Objective:** Build the layer that detects incoming calls and can act on them (warn/reject), using the smallest possible permission footprint.

**Step-by-step instructions:**

1. **Research phase (Days 1–2)**
   - Read Android's official `CallScreeningService` documentation
   - Understand `onScreenCall()` callback and `CallResponse` object
   - Check API level requirements (min SDK 24) and confirm your test devices meet this
   - Note: this API can *see* call metadata (number, direction) but does **not** give you audio — that's Part 2's job

2. **Project setup (Day 2–3)**
   - Create new Android Studio project (Empty Activity, Kotlin)
   - Add to `AndroidManifest.xml`:
     ```xml
     <service android:name=".VoxTrapCallScreeningService"
         android:permission="android.permission.BIND_SCREENING_SERVICE">
         <intent-filter>
             <action android:name="android.telecom.CallScreeningService"/>
         </intent-filter>
     </service>
     ```
   - Add only `READ_PHONE_STATE` if required — do not add `READ_CALL_LOG`, `READ_SMS`, or any broader permission

3. **Build the service (Days 4–7)**
   - Create `VoxTrapCallScreeningService extends CallScreeningService`
   - Override `onScreenCall(callDetails: Call.Details)`
   - Start by just logging: call number, timestamp, direction
   - Test: app must be set as the default call screening app (user has to approve this once — Settings > Apps > Default Apps > Caller ID & Spam)

4. **Simulate incoming calls for testing (Day 7)**
   - Use Android Studio emulator → Extended Controls → Phone tab → enter a fake number → Call
   - Or via terminal: `adb emu gsm call 03001234567`
   - Confirm your service's log fires when the fake call comes in

5. **Build the response action (Days 8–10)**
   - Implement `respondToCall(callDetails, response)` where `response` is a `CallResponse` object
   - Two response modes to build: `setDisallowCall(true)` (auto-reject) and a notification-based warning (allow call, but push a heads-up notification)
   - Wire this to a placeholder "risk = true/false" boolean for now (Part 3 will feed the real value later)

6. **Hijack-proofing (Days 11–12)**
   - Confirm only one app can be the active call-screening app at a time (Android enforces this natively) — document this as your justification, don't just assume it
   - Verify the service can't be triggered by anything other than the Telecom system by checking the `BIND_SCREENING_SERVICE` permission is correctly restricting binding

7. **Final audit (before integration)**
   - Open `AndroidManifest.xml` and list every permission requested
   - Cross-check each one is strictly necessary — remove anything not directly used
   - Document this audit in the report as evidence of minimal attack surface

**Deliverable:** working `CallScreeningService` that detects calls, can reject/warn, tested on emulator, permission-audited.

---

### PART 2 — No Leaks (Audio Capture & Speech-to-Text)
**Owner: Fatima Ali**

**Objective:** Get call speech converted to text, and prove zero data ever leaves the device.

**Step-by-step instructions:**

1. **Research phase (Days 1–3)**
   - Confirm: Android blocks the `VOICE_CALL` audio source for third-party apps from Android 9 onward (test this yourself with `MediaRecorder.AudioSource.VOICE_CALL` — expect silence)
   - Decide between two workarounds:
     - **Route A (recommended, no root):** put call on speakerphone, record via normal `MIC` audio source
     - **Route B (cleaner audio, more setup):** run the test call over VoIP (e.g., a simple SIP call or WebRTC test app) where you legally have direct audio stream access

2. **Build Route A — speakerphone capture (Days 4–7)**
   - Use `AudioRecord` or `MediaRecorder` with `AudioSource.MIC`
   - Start recording when `onScreenCall()` fires (coordinate with Warda's service — this needs a hook point)
   - Buffer audio in memory only — **never write to a file**
   - Test on a real device with a call on speaker, confirm audio is captured cleanly

3. **(Optional) Build Route B — VoIP capture (parallel or fallback)**
   - Set up a minimal VoIP test call (e.g., using a simple SIP library or even a WebRTC sample app)
   - Confirm you can tap the raw audio stream directly, no speaker/mic detour needed
   - Use this as your "cleaner" demo path if Route A's audio quality is too noisy

4. **Integrate Speech-to-Text (Days 8–12)**
   - Download Vosk's small offline model (English model first, then Urdu model — check Vosk's model repository for Urdu availability)
   - Add Vosk Android library to `build.gradle`
   - Feed buffered audio chunks into Vosk's recognizer, get streaming or final transcript
   - Test separately with pre-recorded clips before wiring into the live pipeline: record 5 sample sentences per language, run through Vosk, check transcription accuracy

5. **Prove zero data leaves the device (Days 13–15)**
   - Install PCAPdroid (no root needed) or set up Wireshark on a PC with the phone routed through it
   - Run a full test call with your app active
   - Capture and review network logs — confirm zero packets sent by your app during the entire pipeline
   - Screenshot/log this as evidence for your report — this is a core proof point of your proposal

6. **Prove zero disk retention (Days 15–16)**
   - After a test call, check the app's internal storage directory (`/data/data/<package>/`) for any leftover audio/text files
   - Confirm your code never calls `FileOutputStream` or similar on audio/transcript data
   - Document: "in-memory only, cleared on call end" with proof

**Deliverable:** working audio capture + STT pipeline, tested across 3 languages, with documented proof of zero network transmission and zero disk retention.

---

### PART 3 — Smart Detection (Scam Classifier)
**Owner: Usman Azhar**

**Objective:** Turn transcript text into a scam/not-scam decision, and make sure it's hard to evade.

**Step-by-step instructions:**

1. **Research phase (Days 1–3)**
   - Collect real-world examples of OTP/payment scam phrasing (news reports, awareness campaigns by banks/PTA, personal knowledge)
   - Identify categories: OTP-request phrases, urgency phrases, impersonation phrases (claiming to be bank/telecom staff), payment-approval requests
   - Do this across English, Urdu, and Roman Urdu separately — patterns differ per language

2. **Build the dataset (Days 4–7)**
   - Write/collect at least 40–60 example sentences: half "scam-like," half "normal call" (mix in innocent calls mentioning banks, so you're not just detecting the word "bank")
   - Organize as a simple CSV or JSON: `{ text: "...", label: "scam"/"normal", language: "en"/"ur"/"roman-ur" }`
   - Split roughly 70/30 for building rules vs. testing later

3. **Build rule-based detector v1 (Days 8–12)**
   - Define keyword/phrase lists per category per language (e.g., "OTP", "verification code", "otp bata dein", "turant", "abhi")
   - Build simple scoring logic: e.g., +2 points per OTP-request phrase, +1 per urgency phrase, +2 per impersonation phrase
   - Set a threshold (e.g., score ≥ 3 = high risk) — tune this against your test set
   - Output a simple boolean/risk-score that Part 1 can consume in `respondToCall()`

4. **Adversarial testing (Days 13–16)** — this is the "make it hard to evade" part
   - Try to beat your own detector: misspell "OTP" as "O.T.P" or "otp" in different casing, mix Urdu and English mid-sentence ("sir aap ka OTP verification k liye chahiye"), rephrase without trigger words ("give me that number that just came")
   - Log every successful evasion, patch the rule set to catch it
   - Repeat until evasions become meaningfully harder to find (document what you tried, even the ones that still get through — this is good for your report's limitations section)

5. **(Stretch, only if time allows) Explore v2 trained classifier (optional, later weeks)**
   - If time permits, try a small Naive Bayes or lightweight TF-Lite text classifier trained on your dataset
   - Compare accuracy against v1 rule-based system — only replace v1 if it's clearly better, otherwise keep the simpler rule-based system as your primary (it's easier to explain and defend)

6. **Evaluate and document (ongoing)**
   - Run your held-out 30% test set through the final detector
   - Record: accuracy, false-positive rate, false-negative rate
   - Keep this as your results table for the report

**Deliverable:** working keyword/rule-based classifier tested across 3 languages, evasion-tested, with documented accuracy numbers.

---

### PART 4 — Self-Defense (Runtime Security & Rooted Testing)
**Owner: Muhammad Abdullah**

**Objective:** Protect the app itself, and build the rooted-device proof-of-concept for full carrier-call access.

**Step-by-step instructions:**

1. **Research phase (Days 1–3)**
   - Research Magisk (rooting tool) — read setup docs for your specific test phone model
   - Research what root access unlocks specifically for call-audio capture (e.g., accessing `/dev/` audio nodes directly, or using root-only call-recording libraries as reference)
   - Identify a cheap old Android phone (Android 7–9 preferred — easier to root than 11+)

2. **Root the test device (Days 4–7)**
   - Back up the phone fully before starting (rooting can brick devices)
   - Unlock bootloader (varies by manufacturer — research your specific model)
   - Flash Magisk following official documentation
   - Verify root access with a root-checker app

3. **Test full call-audio capture on rooted device (Days 8–12)**
   - Using root access, attempt direct access to call audio (bypassing the `VOICE_CALL` restriction that blocks unrooted apps)
   - Reference existing open-source rooted call-recorder projects for the technical approach — don't build this from scratch
   - Confirm you can capture real carrier-call audio (not speakerphone workaround) on this device
   - Feed this into Fatima's STT pipeline to prove the *full* pipeline works end-to-end when proper access exists

4. **Verify zero data retention — rigorously (Days 13–15)**
   - After a test call, inspect the app's memory (not just files) — use Android Studio's Profiler to check for lingering audio buffers or transcript strings after a call ends
   - Confirm garbage collection actually clears sensitive data — don't just assume it based on code review
   - Document this with screenshots/profiler logs as evidence

5. **Threat-model the app itself (Days 15–18)**
   - Write out: "If VoxTrap were compromised by malware, what could an attacker get?"
   - Consider: can another app read your in-memory buffers? Is the app process properly sandboxed? Could a malicious accessibility service intercept your notifications/warnings?
   - For each risk identified, note current mitigation or flag as a limitation

6. **Separate research vs. production clearly (ongoing, for report)**
   - Document explicitly: the rooted device is a **research testbed only**, used to prove what's possible with proper permissions
   - The **actual proposed product** stays unrooted, permission-minimal (Part 1's design) — root is never part of the real deployment plan
   - This distinction is important — make it a clearly labeled section in the final report

**Deliverable:** rooted test device with working full call-audio capture (proof-of-concept), documented zero-retention verification, and a written threat model of the app itself.

---

## 7. Known Problems & Solutions Summary
| Problem | Cause | Solution | Owner |
|---|---|---|---|
| Can't access carrier call audio on Android 9+ | Google blocks `VOICE_CALL` source | Speakerphone/VoIP capture | Part 2 |
| Full carrier access needs root | Platform restriction | Rooted testbed, kept separate from production design | Part 4 |
| No public EN/UR/Roman Urdu scam dataset | Doesn't exist | Build own labeled dataset | Part 3 |
| Emulator can't capture real audio | No real telephony hardware | Use emulator only for call-detection logic | Part 1 |
| Scammers may evade keyword rules | Simple rules are easy to dodge | Built-in adversarial testing | Part 3 |
| Sensitive data lingering in memory | GC timing, buffer reuse | Profiler-verified memory clearing | Part 4 |

---

## 8. Rotation Plan
2-week cycles. Everyone rotates through all 4 parts for shared understanding; ownership (and final accountability) stays fixed regardless of rotation.

| Cycle | Warda | Fatima | Usman | Abdullah |
|---|---|---|---|---|
| Weeks 1–2 | Part 1 | Part 2 | Part 3 | Part 4 |
| Weeks 3–4 | Part 4 | Part 1 | Part 2 | Part 3 |
| Weeks 5–6 | Part 3 | Part 4 | Part 1 | Part 2 |
| Weeks 7–8 | Part 2 | Part 3 | Part 4 | Part 1 |
| Final weeks | All converge: integration, testing, demo prep, report writing |

**Handoff rule:** 15-minute handoff at the end of each cycle between outgoing/incoming person per part — what's done, what's broken, what's next.

Docs, testing, and pitch-prep happen alongside whichever part is active each cycle, not as a separate track.

---

## 9. Demo Plan
1. Simulate/place an incoming call (speakerphone or VoIP route, or rooted device for full version)
2. Read a scripted scam line during the call
3. Show the app detecting it and triggering warning/auto-reject in real time
4. Show network monitor logs confirming zero data transmission throughout
5. Present rooted-device test as the "full-permission future version" proof-of-concept
6. Present accuracy/false-positive numbers from Part 3's test set
7. Briefly present the self-defense threat model (Part 4) as the project's differentiator
