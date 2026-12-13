# VoxTrap: call audio works — next step for the group

**Date:** 12 Dec 2026
**Device:** Infinix X6816C, Android 11 (API 30), SIM installed
**App:** com.example.voxtrap, debug build
**Status:** call audio is audible while our accessibility service is enabled. Pipeline integration is the next chunk.

## 1. Result in one line

Yes, we can hear a real call. With audio source `VOICE_RECOGNITION` and the phone on speakerphone, our app records non-silent call audio, but only while `VoxAccessibilityService` is enabled in Settings. No root needed and no extra runtime permission.

Earlier this page said "No accessibility service, no root, no special permission" (superseded 12 Dec: see Finding below).

## Finding: call capture needs an enabled accessibility service on this phone

Measured on the Infinix X6816C (Android 11) on 12 Dec:

- Audio source `MIC` is silenced during a call: 80 of 80 blocks logged `rms=0`, `silenced=true`, `audioMode=MODE_IN_CALL`.
- Audio source `VOICE_RECOGNITION` with speakerphone on captured call audio **while `VoxAccessibilityService` was enabled**.
- Disabling or removing the service stopped the capture. Enabling it again brought the capture back.

So the audio source alone is not enough on this phone: the accessibility service is what makes Android share the call audio with us. This is a one-phone finding. It matches Android's audio-sharing documentation, which allows accessibility services to capture during a voice call.

### Consequences

- The PRD claim that VoxTrap needs "only the call-screening permission" is no longer true. Enabling the service is a required setup step, not an optional extra.
- Threat model: accessibility is a powerful permission. Our service reads no screen content (`canRetrieveWindowContent="false"`, empty event callbacks), the app still has no network access, and no audio or text is written to disk. Those are the points to state plainly.
- Demo checklist: service ON in Settings > Accessibility, battery unrestricted for the app, speaker on, volume at maximum. Do not reinstall the app afterwards, because a reinstall can switch the service off.

## 2. Evidence

- Real answered call on 12 Dec, speakerphone on, 22 s.
- 44 half-second blocks, `silenced=false` on all of them.
- `maxRms=0.0456`, peaks up to `0.172`, `audioMode=MODE_IN_CALL`, `speaker=true`.
- The gate passed under the new rule (at least 10% of the call at speech level).
- Control from the same project: source `MIC` was fully silenced (`rms=0.0000`, `silenced=true`). The audio source is what matters, not the app type. (superseded 12 Dec: the audio source still matters, but the enabled accessibility service is also required — see Finding above.)
- Everything stays in memory: no audio or text on disk, no network, no new permissions.

## 3. What this changes

- The blocker in `MIC_GATE_FINDINGS.md` is resolved for this phone: the real-carrier-call demo is viable on one device.
- The accessibility experiment (`VoxAccessibilityService`) is not needed. Keeping an accessibility service in a security-focused app is a liability; it should be removed or permanently disabled before the demo. (superseded 12 Dec: see Finding above — the service is required for call audio on this phone and stays in the product.)
- The next work is the pipeline: microphone -> Urdu speech-to-text -> rules -> verdict -> end call. The last step already exists (call cutter plus auto-cut test from chunk 5).

## 4. What is not proven yet

- How well Urdu speech-to-text works on call audio played through a speaker (volume, echo, background noise).
- Whether other phones or Android versions behave the same. Silencing depends on device and source, so this phone's result is not a universal guarantee.
- The gate measured audio levels; it did not formally separate the caller's voice from room noise. The levels and peaks during the call indicate real audio, and this is enough to proceed.

## 5. Questions for the group

1. **Approve the path?** Proceed with pipeline integration using `VOICE_RECOGNITION` + speakerphone for the demo: yes or no.
2. **Which speech-to-text?** It must run offline, in memory only, with no new network access. Options: Android's on-device `SpeechRecognizer`, Vosk, or another Urdu-capable engine. This decides the dependencies, so it needs a group decision.
3. **Accessibility code:** remove `VoxAccessibilityService` (recommended), or keep it disabled in the repo as a debug tool? (superseded 12 Dec: see Finding above — keep it, the app needs it for call audio.)
4. **Demo script:** a 20-40 s scripted Urdu scam call, real SIM call, speaker on. Who plays the caller, and who writes the script?
5. **Order of work:** speech-to-text first, or wiring the existing rules/verdict first?

## 6. Recommendation

Take the yes: move to pipeline integration now. Keep the mic gate as the regression test, and settle question 2 (STT engine) first because it controls the dependency list. (superseded 12 Dec: see Finding above — do not remove the accessibility service; the demo needs it enabled.)
