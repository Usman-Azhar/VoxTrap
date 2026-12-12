# VoxTrap: accessibility capture test (chunk 4b)

**Date:** 12 Dec 2026
**Device:** Infinix X6816C, Android 11 (API 30), SIM installed
**App:** com.example.voxtrap, debug build
**Status:** build and idle smoke test done. Real-call result still to be measured.

## 1. What we did

Android silenced the normal microphone on a real call (see `MIC_GATE_FINDINGS.md`). The docs say an accessibility service may capture voice-call audio, so we built a debug test for that path.

- Extracted the recording loop into one shared class, `GateRecorder`. It keeps the same 0.5 s blocks, RMS and peak log lines, the `silenced` flag, the in-memory 10 s buffer that is wiped on stop, and the `GATE` verdict at hang-up. Only the log tag changes: `MIC` for the foreground service, `ACC` for the accessibility service.
- `MicGateService` now uses `GateRecorder` and keeps its notification, call tracking and auto-cut test.
- Added `VoxAccessibilityService`: it records while the phone is in a call, but reads no screen content. `onAccessibilityEvent` and `onInterrupt` are empty. It exposes a live `instance` so the test screen can start and stop the recorder.
- Added a config with `canRetrieveWindowContent="false"` and only `typeWindowStateChanged` events, plus a manifest entry that needs the system-only `BIND_ACCESSIBILITY_SERVICE` permission. No new app permissions, no INTERNET.
- Added four screen controls: open Accessibility settings, the `CONNECTED / NOT CONNECTED` status line, start the gate in the accessibility service, and stop it. Default source is now `VOICE_RECOGNITION`.
- Documented in `ARCHITECTURE_DAY1.md` that this is a debug experiment and belongs in the threat model.

## 2. How it works

1. The user enables **VoxTrap mic test** in Settings > Accessibility > Installed apps. Android then keeps the service bound and sets `VoxAccessibilityService.instance`.
2. Pressing **4b-2** calls `startGate(source, mode)` on that live instance. The service creates `GateRecorder(this, source, mode, "ACC")` and its own `CallStateMonitor`.
3. `AT_ANSWER` starts recording when the call is answered; `ALWAYS` starts at once and keeps going. This mirrors the foreground service exactly.
4. Each 0.5 s block logs `src`, `mode`, `rms`, `peak`, `silenced`, `audioMode` and `speaker` under the `ACC` tag. Audio stays in a 10 s RAM buffer and is zeroed when recording stops.
5. When the call drops, the gate writes a verdict. `PASS` requires at least 10% of the call at speech level (RMS >= 0.01, minimum 2 blocks) and no silenced blocks. Otherwise it reports `FAIL (silenced)`, `FAIL (too brief)` for a single spike, or `FAIL (no audio)`.
6. Pressing **4b-3** stops the recorder, wipes the buffer and stops call tracking.

## 3. What is verified so far

- Build succeeds, app installed on the test phone.
- The accessibility service connects and disconnects cleanly (`[ACC] accessibility service connected`).
- With mode `Always` and source `VOICE_RECOGNITION`, the accessibility service records in a quiet room: `rms` about 0.002-0.004, `silenced=false`, no crash. So capture from that context works.
- The refactored foreground service still works: identical `[MIC]` lines, `buffer wiped`, `service stopped`.
- The `4b-2` button gives a clear message when the service is not enabled.
- Status line shows `CONNECTED` once the service is on (and is refreshed on resume).
- **12 Dec, 22 s real call, speaker on:** the *ordinary foreground service* with `VOICE_RECOGNITION` recorded `silenced=false` on all 44 blocks, `maxRms=0.0456`, and levels up to `rms=0.0182 peak=0.172`. Accessibility was not needed for this. The earlier silenced result used source `MIC`, so the audio source appears to matter on this phone.

## 4. What is not verified yet

Whether the audio we hear during a speaker call is the **caller's speech** and not room noise. One 22 s speaker call produced speech-like levels in a few blocks, but it was too short for a silence/talk comparison and its block lines were pushed out of the 300-line on-screen log. The next test is a 40 s call: 10 s silence, 15 s talking, 10 s silence, nobody touching the phone. With the new verdict the `GATE` line also reports `speech=N (X%, need M)`, so one screenshot is enough.

## 5. Security notes

- The service is debug-only and reads no screen content. It has no event or window access enabled in its config.
- No audio or text is written to disk; the buffer is memory-only and wiped.
- No new permissions and no network access. The manifest entry is the standard accessibility binding, not a runtime permission.
- Accessibility is a powerful permission. Keep it enabled only on the test phone, disable it after the experiment, and put it in the threat model if the approach is ever used outside debugging.

## 6. How to run the decisive test

1. In VoxTrap select source `VOICE_RECOGNITION`, mode `At answer`, then press **4. Start protection** (no accessibility permission needed for this run).
2. Call the phone from the second phone, answer, and leave it on speakerphone. Do not touch the phone during the call.
3. Caller stays silent 10 s, talks normally 15 s, stays silent 10 s.
4. Watch the `[MIC]` lines: `speaker=true`, `audioMode=MODE_IN_CALL`, `silenced=false`, and `rms` that rises only while the caller talks.
5. Hang up and read the `GATE` line, which now reports `speech=N (X%, need M)`. `PASS` means at least 10% of the call was at speech level; `FAIL (too brief)` means only a spike. Optionally repeat with **4b-2** to compare the `ACC` line, and with source `MIC` as a control.

## 7. Why it matters

If the source test is a clean `PASS`, the project can keep the real-carrier-call demo on one phone and needs no new plan. If `VOICE_RECOGNITION` is silenced too, the evidence is complete and the decision falls back to the options in `MIC_GATE_FINDINGS.md` (recommended: app-owned call). Either way the test is cheap and settles the question.
