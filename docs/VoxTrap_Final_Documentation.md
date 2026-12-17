# VoxTrap: On-Device Real-Time OTP and Payment Scam Call Detection

**Final Project Documentation**  
**Course:** CY321 — Secure Software Design · **Instructor:** Dr. Zubair Ahmad  
**Semester:** Fall 2026

| Team member | Registration no. | Responsibility (PRD part) |
|---|---|---|
| Warda Gul | 2024663 | Part 1 — Access Control (call interception) |
| Fatima Ali | 2024173 | Part 2 — No Leaks (audio capture and speech-to-text) |
| Usman Azhar | 2024653 | Part 3 — Smart Detection (rules and scoring) |
| Muhammad Abdullah | 2024321 | Part 4 — Self-Defense (runtime security and threat analysis) |

---

## Abstract

VoxTrap is an Android application that listens to an incoming phone call on the device itself, converts the speech to text, and detects Urdu and Roman Urdu OTP and payment scams in real time. It is designed for the Pakistani threat landscape, where scammers impersonate banks, NADRA, FIA, Easypaisa and JazzCash and pressure victims into sharing OTPs, CNIC numbers or sending money. The app runs entirely offline: it declares no `INTERNET` permission, keeps audio and transcripts in memory only in release builds (a debug-only clip button exists in debuggable builds), logs transcript text only in debuggable builds, and keeps only one boolean setting (`auto_cut`) in `SharedPreferences`. Audio is captured while the phone is on speakerphone, transcribed by a native `whisper.cpp` build (`ggml-small-q5_1.bin`, language `ur`), and scored by 77 explainable regex rules across 11 concepts with thresholds SAFE (<2), SUSPICIOUS (2–3) and SCAM (≥4). On SCAM, VoxTrap ends the call once via `TelecomManager.endCall()`; on SUSPICIOUS it posts one warning notification. The key device finding is that Android 11 silences an ordinary app's microphone during a call: VoxTrap needs the `VOICE_RECOGNITION` audio source **and** an enabled accessibility service (which reads no screen content) to hear the speakerphone. This report documents the architecture, security requirements, rule design, verified evidence, and honest limitations.

**Keywords:** scam call detection, Roman Urdu, on-device speech recognition, whisper.cpp, Android security, rule-based classifier, privacy by design.

---

## 1. Introduction and Problem Statement

Scam calls that extract one-time passwords (OTPs) or trick users into approving payment requests are a growing form of social-engineering fraud in Pakistan [1], [3]. The victim is typically using Easypaisa or JazzCash, or receives a call from someone claiming to be a bank officer, NADRA official or FIA investigator. The caller creates urgency ("foran", "warna account band ho jayega"), threatens account blocking or arrest, and asks for an OTP, CNIC number, card details or an advance fee.

Existing carrier-level defences — number blacklists and caller-ID reputation — do not inspect call content, so they fail against unflagged, spoofed or new numbers [1], [13]. A content-level, on-device detector is therefore needed. The project brief (PRD) proposed VoxTrap: an Android app that screens incoming calls, transcribes live call audio on the phone, scans the text for scam patterns in English, Urdu and Roman Urdu, and either warns the user or automatically terminates the call. The demo target is a spare **Infinix X6816C running Android 11 (API 30)** with a SIM; a second phone calls it while it is on speakerphone.

**Project goals.** (G1) Detect OTP and payment-scam calls from live speech; (G2) operate completely on-device with zero network access and no persistence of sensitive data; (G3) act automatically by cutting the call once a scam verdict is reached; (G4) keep the design explainable and auditable through rules, logs and a debug-only panel; and (G5) demonstrate the security properties required by the secure-software-design course: least privilege, no data leaks, self-defence and threat analysis.

**Scope decisions and deviations (stated honestly).**

- **Language scope.** The PRD named English, Urdu and Roman Urdu. The implemented rule set focuses on **Roman Urdu and Urdu script**; English scam phrases are partially covered because many keywords (OTP, CNIC, bank, account, AnyDesk, customs) are shared. Urdu written in Latin script is the most common informal texting style in Pakistan, and the supplied dataset is Roman Urdu scam calls [1].
- **Permissions.** The PRD assumed "only the call-screening permission" would be needed. On the test phone this is not enough (Section 3). VoxTrap also declares six permissions (four runtime-authorized: phone state, answer calls, microphone and notifications; plus two normal foreground-service permissions) and requires the user to enable an accessibility service that is deliberately restricted to capturing call audio.
- **Rooted testbed (Part 4).** Rooting/Magisk was planned in the PRD as an alternative research path. Once the accessibility-service route worked, root was not needed for the product, so Part 4 focused on runtime safety, logging discipline and honest threat analysis instead of a rooted testbed.
- **Auto-cut default.** Auto-cut is ON by default; the user can turn it off on the home screen, after which VoxTrap only notifies on SUSPICIOUS calls and never cuts. `auto_cut` is the only persisted setting.

---

## 2. Threat Model and Security Requirements

A defensive app that listens to phone calls is itself a high-value target [1], [10]. VoxTrap's threat model therefore treats the tool's own data handling as a primary security problem.

**Assets.** Call audio (private conversation and any spoken OTP/CNIC), transcripts, the auto-cut decision and its settings, the rule file and the Whisper model file, and the user's money and credentials.

**Adversaries and mitigations.**

| Threat / adversary | How it could happen | Mitigation in VoxTrap |
|---|---|---|
| Remote scammer (social engineering) | Caller persuades victim to reveal OTP or pay | On-device transcript scoring; SUSPICIOUS warning; SCAM auto-cut |
| Network eavesdropper or exfiltration | App or dependency sends audio/text to a server | **No `INTERNET` permission**; no networking dependency; CMake links only `ggml` and `log` |
| Local malicious app or backup extraction | Reads VoxTrap's private files or backups | No audio/transcripts stored; only boolean `auto_cut` in private `SharedPreferences`; `allowBackup=false` |
| Accidental leak via logs or UI | Transcript appears in Logcat, crash log or screen | Transcript shown/logged **only** when `FLAG_DEBUGGABLE` is set; release builds log scores, levels, rule IDs and timings only |
| Misuse of accessibility permission | A service with accessibility access could read screen content | Config sets `canRetrieveWindowContent="false"` and only `typeWindowStateChanged`; both callbacks are empty; nothing from events is stored or logged |
| Tampered model or rule file | Model file in shared external app folder edited via ADB | Model is read-only data; rules are compiled into the APK assets; integrity hashing of the model is listed as future work |
| Native crash or unsafe JNI use | Malformed audio or concurrent calls to Whisper | JNI catches exceptions, one lock serialises Whisper, one load guard, worker wraps each chunk in `try/catch`, log line before the native call |
| False auto-cut (availability) | Legitimate bank/telecom call scored SCAM | Protective rules with negative weights; SUSPICIOUS only notifies; one cut per call; user toggle; thresholds are provisional and need calibration |

**Security requirements and how they are met.**

| # | Requirement | Implementation evidence |
|---|---|---|
| R1 | Zero network access | `AndroidManifest.xml` has no `INTERNET`; no HTTP/socket libraries; native build has no network code |
| R2 | No audio or transcript at rest | `GateRecorder` uses an in-memory 10 s ring buffer; `LivePipeline` holds chunks/text in RAM and clears them on IDLE. Only file write is the debug clip (`files/debug_call.wav`, 60 s), allocated only in debuggable builds, deleted on app start. Only preference: `auto_cut` boolean |
| R3 | Transcript confidentiality | `LivePipeline.isDebuggable()` guards every log/display of transcript text; `EventLog` applies the same rule; release UI shows only score, level and concept labels |
| R4 | Minimal, justified permissions | `READ_PHONE_STATE` (call state), `ANSWER_PHONE_CALLS` (`endCall`), `RECORD_AUDIO`, `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_MICROPHONE` (diagnostic mic service), `POST_NOTIFICATIONS` (Android 13+ alerts). No call log, SMS or contacts permission |
| R5 | No phone-number processing | `CallStateMonitor` deliberately ignores the `phoneNumber` argument; `CallSession` stores no number; `ScamScreeningService` logs only "incoming call screened (ring)" and always allows the call |
| R6 | Backup and extraction disabled | `allowBackup="false"`, `dataExtractionRules` and `fullBackupContent` XML resources set |
| R7 | Debug features are separated and gated | Debug panels live in their own files (`RuleDebug.kt`, `WhisperDebug.kt`, `PipelineDebug.kt`, `DeveloperTools.kt`) and are called from `MainActivity` only inside a debuggable check; `test_vectors.json` exists only in debug assets |
| R8 | Explainable actions | Every verdict logs matched rule IDs and concept contributions; the UI shows plain-English concept labels; pseudo-transcript and self-test paths never cut a real call |

**Accessibility disclosure.** Enabling VoxTrap's accessibility service is a real privilege and is honestly disclosed here. The service's XML sets `canRetrieveWindowContent="false"`, requests only window-state-change events, and the Kotlin class overrides `onAccessibilityEvent` and `onInterrupt` with empty bodies. Its sole job is to host the `GateRecorder` that Android permits to capture call audio. A user who does not want to grant accessibility cannot use the live audio capture on this device.

---

## 3. System Architecture and the Key Platform Finding

VoxTrap is one Android app module (`com.example.voxtrap`, Kotlin 2.2.10, Jetpack Compose, minSdk 29, compile/target SDK 37, AGP 9.4.1, Gradle 9.6.0, NDK 28.2, CMake 3.22.1, only `arm64-v8a`). It is split into a call-control layer, a capture layer, an in-memory detection pipeline, and action/UI layers. Figure 1, at the end of this section, shows the architecture and the trust boundary.

**The key finding: Android 11 silences the microphone during a call.** Early on the team built a microphone gate (`GateRecorder`, `MicGateService`) to measure audio during real calls on the Infinix X6816C (Android 11). With the standard `MIC` source and the phone on speakerphone, a 40 s call produced 80 of 80 blocks with `rms=0.0000`, `silenced=true` and `audioMode=MODE_IN_CALL`; "always" mode (recording started before the call was answered) gave the same result. A no-call control gave normal levels (`rms` 0.004–0.010). This is Android's platform rule, not an app bug: ordinary apps are not allowed to capture voice-call audio.

| Condition (Infinix X6816C, Android 11) | Result |
|---|---|
| `MIC` source, 40 s real call, speaker on, at-answer and always modes | 80/80 blocks silent (`rms=0.0000`, `silenced=true`) |
| No-call control, same code | Normal levels (`rms` 0.004–0.010), not silenced |
| `VOICE_RECOGNITION` + speaker on, accessibility service **enabled** | 22 s call: 44/44 blocks `silenced=false`, maxRms 0.0456, peak 0.172 |
| `VOICE_RECOGNITION`, 20 s real call with accessibility enabled (14 Dec 2026) | 39 blocks, 82% speech-level blocks, maxRms 0.204, `GATE: PASS` |
| Accessibility service disabled or removed | Capture stops; re-enabling in Settings restores it |

The consequence is that **`VoxAccessibilityService` is part of the product flow**, not a debug experiment. Android's audio-sharing documentation allows accessibility services to capture during a voice call [16]. The caller's voice is not read from the telephony stream directly; it reaches the app as sound from the **speakerphone** entering the microphone. This is a single-phone finding and must be re-tested on other devices and Android versions. It also drives the pre-demo checklist: accessibility service ON, speaker ON with volume at maximum, battery unrestricted, and **no reinstall after setup** (a reinstall can switch the accessibility service off).

![Figure 1 — VoxTrap architecture inside the phone trust boundary](diagrams/fig1_architecture.svg)

*Figure 1. Components of VoxTrap and the data flow inside the phone. Every box except the external model file lives in memory; the model file is read-only input to `whisper.cpp`.*

---

## 4. How VoxTrap Works End to End

Figure 2 shows the lifecycle of one incoming call and Figure 3 illustrates the audio chunking and rolling text window.

![Figure 2 — Lifecycle of one incoming call](diagrams/fig2_lifecycle.svg)

*Figure 2. Call lifecycle from RINGING to IDLE, showing the cadence of chunks and when actions can occur.*

| Stage | Component(s) | What happens |
|---|---|---|
| Ring | `ScamScreeningService`, `CallStateMonitor`, `ModelKeeper` | Android binds the screening service because VoxTrap holds the call-screening role. `onScreenCall` logs "incoming call screened (ring)" for incoming calls and always responds with an empty `CallResponse` (allow, never reject at ring time). `CallStateMonitor` reports `RINGING` (Android 11 uses `PhoneStateListener`; Android 12+ uses `TelephonyCallback`). `ModelKeeper` starts loading the Whisper model on a background thread |
| Answer | `VoxAccessibilityService`, `GateRecorder`, `CallSession` | `CallSession` records answer time (`OFFHOOK`). `GateRecorder` (tag `ACC`) records with `AudioRecord` at 16 kHz mono PCM16 in 0.5 s blocks (8,000 samples), source `VOICE_RECOGNITION`. It logs RMS, peak, `silenced`, audio mode and speaker state, and keeps a 10 s in-memory ring buffer that is zeroed on stop |
| Chunking | `LivePipeline.onAudio`, `PipelineConfig` | Blocks are collected into 6 s chunks (96,000 samples) with 1 s overlap, so after the first chunk a new chunk completes every 5 s. Each chunk remembers its loudest 0.5 s block RMS; chunks with `maxBlockRms < 0.006` are skipped as quiet. A `LinkedBlockingQueue` holds at most 2 waiting chunks and drops the oldest on backlog. When both recorders run, the pipeline accepts only `ACC` and logs that the other source is ignored |
| Speech-to-text | `LivePipeline` worker, `WhisperEngine`, `WhisperLib`, JNI, `whisper.cpp` | One daemon thread (`VoxPipeline`) takes chunks in order. If no model is loaded it loads `ggml-small-q5_1.bin` from `/sdcard/Android/data/com.example.voxtrap/files/`. `WhisperEngine.transcribe` calls the JNI bridge (`whisper.cpp` [17], an open-source implementation of Whisper [18]) with language `ur`, 4 threads, empty prompt and `audio_ctx=0`. Calls are serialised by one lock; a load guard prevents double loading. The result is checked against the call generation so late results after hang-up are dropped |
| Filtering and window | `LivePipeline.rejectReason` | Empty output is rejected. If a text has ≥8 words and fewer than 30% unique words it is rejected as a repetition loop. Texts whose normalized tokens are all echo keywords (otp, cnic, bank, account, easypaisa, jazzcash, music) are rejected. Accepted texts enter a rolling window of the last 5 accepted chunks (≈30 s of conversation) |
| Scoring | `RuleEngine` | The joined window text is normalized and matched against 77 rules from the APK asset `rules.json`. Per-concept sums are capped at +4 (PROTECTIVE floored at −4), then summed: total < 2 is SAFE, 2–3 is SUSPICIOUS, ≥ 4 is SCAM. Score, level and concept labels are published to the UI |
| Action | `LivePipeline.act`, `VerdictHandler`, `CallCutter` | Once per call, if level is SCAM **and** the phone is still `OFFHOOK` **and** auto-cut is ON **and** the call was not yet cut **and** the chunk is not a self-test, `CallCutter.endCall()` calls `TelecomManager.endCall()` (requires `ANSWER_PHONE_CALLS`) and posts "VoxTrap ended a suspicious call" if it succeeded. If the level is SUSPICIOUS and the call is answered, one notification "VoxTrap: this call looks suspicious" is posted. A self-test chunk never cuts |
| Hang-up | `CallSession`, `LivePipeline.reset`, `GateRecorder`, `ModelKeeper` | On `IDLE`, call length is logged, "last call" line stores only level and score, and `reset()` clears window, queue and once-per-call flags while bumping a generation counter. `GateRecorder` prints a `GATE` verdict and wipes its buffer. `ModelKeeper` frees the model 60 s after IDLE unless a new ring arrives |

**Tuning constants (all in memory, none persisted except `auto_cut`).** Sample rate 16,000 Hz mono PCM16; block 0.5 s (8,000 samples); ring buffer 10 s; chunk 6 s with 1 s overlap; quiet threshold `maxBlockRms < 0.006`; queue capacity 2; rolling window 5 chunks; Whisper language `ur`, 4 threads, `audio_ctx` 0; model `ggml-small-q5_1.bin` (quantised Whisper small); auto-cut default ON; model free delay 60 s; notification IDs 7 (cut) and 8 (suspicious); debug clip 60 s; `EventLog` keeps 300 lines. `PipelineConfig` fields (threads, audio_ctx) and the model file name can be changed in the debug Whisper panel without rebuilding.

**Model lifecycle and robustness.** `ModelKeeper` de-duplicates repeated call-state reports (both monitors can report the same state), loads the model on `RINGING`/`OFFHOOK`, and frees it 60 s after `IDLE`. If the worker finds no loaded model, it loads the model itself before transcribing; if the file is missing, the status becomes "Model missing" and chunks are dropped. If STT takes longer than the 6 s chunk, a "PIPE slow" line is logged. Every stage logs under tag `PIPE` (including in release) so dropped chunks or a missing model can be diagnosed from Logcat without exposing transcript text.

![Figure 3 — Chunking, overlap and rolling window](diagrams/fig3_chunking.svg)

*Figure 3. 0.5 s blocks are grouped into 6 s chunks with a 1 s overlap; the last 5 accepted chunk texts form the scored window.*

---

## 5. Data, Rules and Detection Design

**Dataset and acknowledgements.** The Roman Urdu scam-call dataset used to develop and check the rules was supplied by the authors of "Using LLM-Generated Data to Create a Roman Urdu Scam Call Detector" [1] (Muhammad Hasnain, Sameed Irfan and Aswad Sheeraz; an earlier version appeared in [2]). We are grateful to them. The dataset is confidential research data: it is excluded from version control, not shipped in the APK, and not reproduced in this report. In their paper the authors generate multilingual scam and non-scam scam-call dialogues with a large language model, then test classifiers on a human-written test set of more than 100 genuine call samples; Naive Bayes achieved the best result at 93.9% accuracy [1]. Ayaz et al. [3] studied Roman Urdu fraud/spam SMS in Pakistan on a 1,050-message dataset and reported SVM at 99.42% accuracy, Naive Bayes at 97.33% and J48 at 97.90%. SMS spam is not the same as live scam calls, but both studies confirm that Roman Urdu is a viable detection signal and that labelled data is scarce.

**Why rules instead of an ML model on the phone.** A trained classifier may generalise better to unseen phrasing, but a rules engine was chosen for the first on-device version because it (i) is fully explainable — each hit names a rule ID and concept; (ii) needs no training pipeline, model-conversion toolchain or large RAM beyond the STT model; (iii) is deterministic and easy to audit for security; and (iv) can be updated by editing `rules.json`. The 4 GB demo phone already carries Whisper in memory. Earlier SMS-spam and Roman Urdu studies used classical classifiers such as Naive Bayes, SVM and decision trees [4]–[7], [14], [15]; synthetic-data work discusses both the promise and the risks of generated training data [11], [12]. An ML classifier can later run alongside the rules, with the rule score as an explainable feature.

**Rule set.** `rules/rules.json` (version 1.1) contains **77 entries** and a **66-entry Roman token map**. Entries are regex rules matched on normalized text. Status values in `rules.csv`: 48 `DATA-BACKED` (≥3 scam rows and ≤1 normal row in the training data; long patterns need 0 normal rows), 20 `LOW-SUPPORT` (domain knowledge with little or no dataset support), and 9 `NO-TRAIN-DATA` (all protective rules). By type: 30 phrase rules, 20 word rules, 18 long pattern rules and 9 protective rules.

| Concept (UI label) | Rules | Positive signals / example terms |
|---|---|---|
| SENSITIVE_INFO (asks for sensitive info) | 13 | otp/oat, cvv, cnic, pin, account number, biometric, card details |
| PAYMENT_DEMAND (demands money) | 6 | fee jama, registration/processing/clearance/customs fee, payment transfer, raqam bhejo |
| IMPERSONATION (claims to be bank/authority) | 8 | bank, NADRA, FIA, Easypaisa, JazzCash, customer care |
| THREAT (threat / account blocking) | 9 | account block, SIM band, suspend, freeze, arrest, case |
| URGENCY (pressure / urgency) | 2 | "foran/turant/jaldi se jaldi" with OTP/CNIC/PIN; verification/confirm/update/KYC |
| LURE (prize / offer lure) | 15 | lottery, lucky draw, inam/prize, claim, BISP/Benazir grant, remittance |
| PRETEXT (verification pretext) | 7 | parcel hold, customs, verification, clearance fee, beneficiary |
| LINK_REMOTE (link / app request) | 6 | AnyDesk, TeamViewer, APK, link |
| SECRECY (asks you to keep it secret) | 1 | "kisi ko mat batana" |
| FAMILY_EMERGENCY (family-emergency money request) | 1 | accident/hospital/emergency with money and urgency words |
| PROTECTIVE (protective warning) | 9 | "hum kabhi aap se OTP nahi mangte", "link par click na karein" (negative weights −1 to −3) |

**Normalization (shared by Python prototype and Kotlin).** Text is NFKC-normalised and lowercased with `Locale.ROOT`; Arabic diacritics, tatweel and zero-width/bidi marks are removed; Urdu letter shapes are unified to standard Urdu forms and Arabic-Indic/Urdu digits are converted to ASCII; dotted/spaced abbreviations are repaired (`o.t.p→otp`, `c.n.i.c→cnic`); thousands commas are dropped (`1,500→1500`); other punctuation and underscores become spaces; and each token is mapped through the Roman token map (for example `kr/krein/karen→karein`, `sa/sy/sey→se`). STT-specific spellings were added in version 1.1 (Urdu-script spellings observed from Whisper for OTP and bank, and the Roman form "OAT"). Because Android's regex engine rejects Python's `Pattern.UNICODE_CHARACTER_CLASS` flag (it throws at class load on Android), the Kotlin port writes the Unicode classes explicitly with `\p{L}`, `\p{N}` and lookarounds so Python `\w`, `\d` and `\b` behave the same way.

**Scoring formula and verdicts.** Each rule is searched once in the normalized text (first match only). For every concept, matched rule weights are summed. Positive concept sums are capped at +4, and the PROTECTIVE sum is floored at −4; the total is the sum of all concept values. Verdict thresholds: **total < 2 → SAFE; 2–3 → SUSPICIOUS; total ≥ 4 → SCAM**. The constants are provisional. Figure 4 shows the scale and worked examples.

**Worked examples.** "Tum jaldi se mujhe OTP batao" matches S01 (SENSITIVE_INFO, +2) and L03 (URGENCY, +2), giving 4 → SCAM with no margin. "hum kabhi aap se otp nahi mangte" matches S01 (+2) and protective N02 (−3), giving −1 → SAFE. A benign news sentence "FIA ki news aa rahi hai, ek officer arrest hua hai" matches S05 (+1) and S17 (+1) → 2 SUSPICIOUS: the design warns but does not cut, which limits the damage of such false alarms. The paraphrased evasion "wo number jo abhi aya hai wo bta do" matches nothing → 0 SAFE; this gap is documented as a known limitation and future work. The test set contains **50 fixed vectors** (28 SCAM, 7 SUSPICIOUS, 15 SAFE) covering Roman Urdu, Urdu script, mixed script, punctuation/number normalization, protective warnings and empty/noise input.

![Figure 4 — Scoring scale and worked examples](diagrams/fig4_scoring.svg)

*Figure 4. Per-concept capping, verdict thresholds and four real vectors from `rules/test_vectors.json` (T01, T37, T34 and T50).*

---

## 6. Testing and Results

This section separates what has been verified from what has not. No accuracy, precision, recall or FPR/FNR figures are claimed for the end-to-end phone pipeline, because that evaluation has not been completed. In particular, `results/stt/summary.csv` has `judged=0`, `ok=0` and blank average WER.

| Test | Result | Evidence |
|---|---|---|
| Rule parity (Python reference scorer vs 50 stored vectors) | **50/50 exact match** (score, level and rule IDs) | Re-run with `scripts/test_whisper.py` logic during documentation |
| Kotlin parity test on phone | Same 50 vectors, run via debug "Run parity test"; parity test exists in `RuleDebugPanel` | To be confirmed on device; Python and Kotlin logic mirror each other |
| Microphone during call (`MIC`) | Fails: 80/80 blocks silenced | `docs/MIC_GATE_FINDINGS.md` |
| Call audio with `VOICE_RECOGNITION` + speaker + accessibility enabled | Works: 44/44 and 39/39 blocks not silenced; `GATE: PASS` (20 s call, 82% speech, maxRms 0.204) | `docs/ACCESSIBILITY_CAPTURE_REPORT.md`, `android/call.txt` |
| Screening and state tracking | Ring logged, RINGING → OFFHOOK → IDLE, call length logged (20 s) | `android/call.txt` |
| End call via `TelecomManager.endCall()` | Verified earlier on the same phone using the `ANSWER_PHONE_CALLS` permission; auto-cut timer ended a real call | Handoff context, chunk 5 verification |
| Pipeline integration (chunk → STT → rules → action) | Implemented; debug self-test sends 6 s synthetic audio through the same queue/worker/STT/rules without cutting | `PipelineDebug.kt`, `LivePipeline.runSelfTest` |
| Live scam-call detection accuracy on phone | **Not measured yet**; needs rehearsals and labelled real calls | — |
| Held-out dataset accuracy / FPR / FNR | **Not computed**; no evaluation script exists in the repository | — |

**Laptop speech-to-text timings.** The Python prototype ran `whisper.cpp` on a laptop CPU against four Urdu audio clips (14–34 s long) to choose a model. Table below uses `results/stt/outputs/timings.csv`; real-time factor (RTF) is processing time divided by audio length (lower is faster; <1 is faster than real time).

| Model | Avg RTF (4 clips) | Per-clip RTF range | Observation from stored outputs |
|---|---|---|---|
| base | 0.49 | 0.14 – 0.78 | Urdu outputs were fragments/repetitions (e.g. "ایک بیٹھا", repeated syllables) |
| medium | 0.85 | 0.72 – 1.01 | Mostly "[موسیقی]" / music tags; one fragment on clip 1 |
| large-v3-turbo | 1.21 | 0.97 – 1.60 | Every clip returned "موسیقی" (music) |

The laptop prototypes confirmed that these models were not accurate enough on the recorded clips to judge rules reliably, and that medium/large are too slow for live call chunks. `ggml-small-q5_1.bin` (about the size class of the "small" model, 5-bit quantised) was pushed to the phone to balance speed and RAM on the 4 GB device. The four-clip transcript quality on the laptop also motivated the `audioCtx=0`, language `ur`, 4-thread configuration and the strict post-STT filters.

**What the STT evidence means.** The stored `results/stt` transcripts are poor, but they came from a laptop prototype and earlier audio clips, not from the final on-phone `VOICE_RECOGNITION` + accessibility capture path. They show that Urdu STT is the weakest link in the chain and that rule-based detection cannot be validated until transcript quality on live phone audio is measured. This is the main remaining evaluation task.

---

## 7. Security Analysis and Limitations

**Security properties achieved.** (1) **Offline by construction:** the manifest has no `INTERNET`, the dependency list is Compose/AndroidX/JUnit only, and the native CMake build links only the static `ggml` build and Android's `log` library; no network library is present. (2) **Data minimisation at rest:** audio and text live only in memory; `GateRecorder`'s ring buffer and live chunks are cleared; the only persistent user setting is one boolean; backups are disabled. (3) **Release-safe logging:** transcript text is gated behind `FLAG_DEBUGGABLE` at every call site (pipeline log, EventLog, UI); release logs contain scores, levels, rule IDs, timings and audio levels, and the UI shows only concept labels. (4) **No number or screen collection:** phone numbers are ignored by the monitor; the accessibility service's config and empty callbacks confirm it does not read window content. (5) **Contained native layer:** JNI catches C++ exceptions, Whisper calls are serialised, and malformed audio cannot crash the worker permanently. (6) **Action safety:** one cut per call, only while answered, only on SCAM, never on self-tests; SUSPICIOUS calls only notify.

**Residual risks and limitations.**

- **Single-device validation.** All audio evidence comes from one Infinix X6816C on Android 11 (API 30). OEM audio policies, speaker loudness and accessibility behaviour may differ on other phones or Android versions (API 29–37), and the app has not been tested on another device. The accessibility dependency was discovered only because the team tested with the service disabled; it is now documented as a requirement.
- **Powerful permission.** Accessibility is a high-trust capability. VoxTrap's code and config prove it does not read screen content, but a user must trust that audit, and a compromised build could abuse the permission. Reinstalling the app can disable the service, and some OEMs may kill or restrict the service unless battery optimisation is disabled.
- **Speakerphone-only capture and privacy.** The caller's voice is captured as sound from the speaker; the call must be on speakerphone at sufficient volume. The call content is audible to people nearby, and headphones/Bluetooth routes were not tested. Echo, noise and reverb all degrade STT.
- **Speech-to-text remains the weakest link.** Urdu is a low-resource language for Whisper; Quranic/Urdu script variations, Urdu-English code-switching, same-sounding words and noisy speaker audio can produce wrong or musical-tag text. The laptop tests produced mostly unusable transcripts. No word error rate has been measured on the phone, and `small-q5_1` accuracy has not been compared against a human reference.
- **Rules are easy to evade.** Regex rules detect known phrases. Paraphrasing, synonyms, code-switching, spelling the OTP digits in words, or avoiding trigger words defeats them; the protected test vector demonstrates one such gap. Only 20 rules are low-support and 48 are data-backed on a private dataset, so rule coverage may overfit that data. Rule weights and thresholds are provisional and uncapped per rule list order.
- **False positives and unwanted cuts.** Legitimate bank, telecom or NADRA calls often mention OTP, CNIC, account blocking and fees, and several benign test vectors score SUSPICIOUS. Protective rules mitigate this, but a legitimate call that reaches 4 points would be cut because auto-cut is ON by default and there is no confirmation delay. The UI switch lets a user disable it, but a first-time user may not expect a wrong cut.
- **Model integrity and storage.** `ggml-small-q5_1.bin` is loaded from the app-specific external files directory (`/sdcard/Android/data/com.example.voxtrap/files/`), accessible over ADB/USB; there is no hash or signature check, so a local attacker with developer access could replace it. The model is not bundled in the APK.
- **Debug exposure.** Debug builds deliberately write up to 60 s of call audio to `files/debug_call.wav` on button press and print transcripts to Logcat/screen. The file is deleted on app start and the buffer is only allocated in debuggable builds, but a debug APK must not be distributed to real users.
- **Part 4 not exercised.** Rooted testing and on-device runtime self-defence experiments (Magisk, memory extraction, PCAPdroid zero-packet proof) were planned in the PRD but not completed; the security claims here rest on manifest/code inspection and log evidence, not on an independent network capture.
- **Build/API notes.** `TelecomManager.endCall()` is deprecated but still works on API 30 with `ANSWER_PHONE_CALLS`; Android versions and OEMs may change this. The `compileSdk 37` / `targetSdk 37` / AGP 9.4.1 stack is recent and works on the test machine, but the release build path (`optimization enable=false`) and shrinker configuration were not audited in depth.

---

## 8. Future Work

1. **On-device evaluation.** Record labelled scam, suspicious and benign calls on the phone, measure WER of Urdu STT, and compute detection rate, precision/recall and FPR/FNR for SAFE/SUSPICIOUS/SCAM thresholds. Compare `small-q5_1` with alternative quantisations and a Roman-Urdu prompt or fine-tuned adapter.
2. **Threshold and rule calibration.** Use the dataset and real call logs to tune rule weights, caps and thresholds; add fuzzy/phonetic matching for STT spelling variants; expand Urdu and English rules; test adversarial paraphrasing systematically and keep an evasion log.
3. **Sounder action policy.** Consider requiring a SCAM score across two consecutive chunks or a short confirmation window before cutting, so legitimate bank calls mentioning OTP/CNIC are less likely to be cut; add an on-screen warning overlay for SUSPICIOUS calls.
4. **Layered classifier.** Evaluate a lightweight on-device model (Naive Bayes / linear SVM / TFLite) trained on LLM-generated plus real data [1], [3], [8], [9], with the rules providing explainable features and a veto. Keep it fully offline and memory-only.
5. **Security hardening.** Hash or bundle the model file; verify release-build logging with `adb logcat` and a packet capture showing zero traffic; test on more devices and Android versions; evaluate whether the accessibility service can be replaced by a supported call-audio API on newer Android releases; add rooted-device tests from Part 4.
6. **Usability and battery.** Add Urdu UI strings, a quick setup check (accessibility, speaker, battery, model present), clearer diagnostics, and measure battery drain and model load time on the 4 GB device.

---

## 9. Conclusion

VoxTrap demonstrates that an offline, privacy-preserving, on-device scam-call detector is feasible on a spare Android 11 phone. The final build combines a call-screening service, a call-state monitor, an accessibility-hosted recorder with a RAM-only 16 kHz PCM pipeline, `whisper.cpp` in native code, a 77-rule explainable classifier over 11 scam concepts, and a once-per-call auto-cut action, all under strict security rules: no `INTERNET` permission, no audio or transcripts on disk, transcript text only in debuggable builds, no phone-number logging, and a single persisted boolean. The project's most important empirical finding is a platform constraint: Android 11 silences the normal microphone during a call, while `VOICE_RECOGNITION` plus speakerphone works only with an enabled accessibility service that reads no screen content. The rule set reaches 50/50 parity on the stored test vectors, and real-call capture produces non-silent, speech-rich audio. The main open problems are honest ones: Urdu STT quality on live phone audio, end-to-end accuracy measurement, false-positive control before auto-cutting, and validation across devices.

---

## Acknowledgment

We sincerely thank **Muhammad Hasnain**, **Sameed Irfan** and **Aswad Sheeraz**, authors of [1], for supplying the Roman Urdu scam-call dataset used in this project and for their paper that guided the rule design. We also thank Dr. Zubair Ahmad for guidance throughout CY321.

---

## References

[1] S. Irfan, A. Sheeraz, and M. Hasnain, "Using LLM-generated data to create a Roman Urdu scam call detector," *Sustainable Business and Society in Emerging Economies*, vol. 7, no. 3, pp. 611–620, Sep. 2025, doi: 10.26710/sbsee.v7i3.3496.

[2] S. Irfan, A. Sheeraz, and M. Hasnain, "Using LLM-generated data to create a Roman Urdu scam call detector," *Southern Journal of Arts & Humanities*, vol. 3, no. 2, pp. 41–48, 2025.

[3] M. Ayaz, S. Nizamani, A. A. Chandio, and K. K. Luhana, "Detection of Roman Urdu fraud/spam SMS in Pakistan using machine learning," *International Journal of Computing and Digital Systems*, vol. 15, no. 1, pp. 1053–1061, Mar. 2024, doi: 10.12785/ijcds/150174.

[4] T. A. Almeida, J. M. G. Hidalgo, and A. Yamakami, "Contributions to the study of SMS spam filtering: new collection and results," in *Proc. 11th ACM Symposium on Document Engineering (DocEng '11)*, 2011, pp. 259–262, doi: 10.1145/2034691.2034742.

[5] C. Cortes and V. Vapnik, "Support-vector networks," *Machine Learning*, vol. 20, no. 3, pp. 273–297, 1995, doi: 10.1007/BF00994018.

[6] P. Geurts, D. Ernst, and L. Wehenkel, "Extremely randomized trees," *Machine Learning*, vol. 63, no. 1, pp. 3–42, 2006, doi: 10.1007/s10994-006-6226-1.

[7] J. D. M. Rennie, L. Shih, J. Teevan, and D. R. Karger, "Tackling the poor assumptions of naive Bayes text classifiers," in *Proc. 20th International Conference on Machine Learning (ICML)*, 2003, pp. 616–623.

[8] S. Sharma, D. Patel, and X. Huang, "Exploring LLM-based real-time detection of phone scams," arXiv:2502.03964, 2024. [Online]. Available: https://arxiv.org/abs/2502.03964

[9] A. Thukral, A. Dhankhar, and A. Singh, "SDG-GAN: Synthetic data generation for fraud detection using generative adversarial networks," arXiv:2109.12546, 2021. [Online]. Available: https://arxiv.org/abs/2109.12546

[10] J. West and M. Bhattacharya, "Intelligent financial fraud detection: a comprehensive review," *Computers & Security*, vol. 57, pp. 47–66, 2016, doi: 10.1016/j.cose.2015.09.005.

[11] R. Lazer, D. Pucci, and E. Thompson, "Optimizing fraud detection models with synthetic data: advancements and challenges," *International Journal of Artificial Intelligence and Data Science*, vol. 4, no. 2, pp. 55–70, 2025.

[12] Financial Conduct Authority, "Using synthetic data in financial services," FCA Synthetic Data Expert Group, 2022.

[13] F. Pervaiz, R. S. Nawaz, M. U. Ramzan, M. Z. Usmani, S. Mare, K. Heimerl, F. Kamiran, R. Anderson, and L. Razaq, "An assessment of SMS fraud in Pakistan," in *Proc. 2nd ACM SIGCAS Conference on Computing and Sustainable Societies (COMPASS '19)*, 2019, pp. 195–205.

[14] M. Khan, S. Ayub, M. Khan, M. Afaq, and F. Tila, "Machine learning for content-based detection of spam SMS in local languages: a preliminary classification of Romanized Urdu messages," *Pakistan Journal of Science*, vol. 71, no. 4, p. 89, 2019.

[15] K. Mehmood, H. Afzal, A. Majeed, and H. Latif, "Contributions to the study of bi-lingual Roman Urdu SMS spam filtering," in *Proc. 2015 National Software Engineering Conference (NSEC)*, 2015, pp. 42–47.

[16] Android Developers, "CallScreeningService," "AccessibilityService," "AudioRecord," "TelecomManager.endCall()," and "Audio sharing during calls" (API guides). [Online]. Available: https://developer.android.com/

[17] G. Gerganov et al., *whisper.cpp* (version 1.9.6) [Computer software]. [Online]. Available: https://github.com/ggml-org/whisper.cpp

[18] A. Radford, J. W. Kim, T. Xu, G. Brockman, C. McLeavey, and I. Sutskever, "Robust speech recognition via large-scale weak supervision," in *Proc. 40th International Conference on Machine Learning (ICML)*, 2023, pp. 28492–28518.
