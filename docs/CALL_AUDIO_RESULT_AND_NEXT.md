# VoxTrap: call audio works — next step for the group

**Date:** 12 Dec 2026
**Device:** Infinix X6816C, Android 11 (API 30), SIM installed
**App:** com.example.voxtrap, debug build
**Status:** call audio is audible. Pipeline integration is the next chunk.

## 1. Result in one line

Yes, we can hear a real call. With audio source `VOICE_RECOGNITION` and the phone on speakerphone, our normal foreground service records non-silent call audio. Android does not silence it. No accessibility service, no root, no special permission.

## 2. Evidence

- Real answered call on 12 Dec, speakerphone on, 22 s.
- 44 half-second blocks, `silenced=false` on all of them.
- `maxRms=0.0456`, peaks up to `0.172`, `audioMode=MODE_IN_CALL`, `speaker=true`.
- The gate passed under the new rule (at least 10% of the call at speech level).
- Control from the same project: source `MIC` was fully silenced (`rms=0.0000`, `silenced=true`). The audio source is what matters, not the app type.
- Everything stays in memory: no audio or text on disk, no network, no new permissions.

## 3. What this changes

- The blocker in `MIC_GATE_FINDINGS.md` is resolved for this phone: the real-carrier-call demo is viable on one device.
- The accessibility experiment (`VoxAccessibilityService`) is not needed. Keeping an accessibility service in a security-focused app is a liability; it should be removed or permanently disabled before the demo.
- The next work is the pipeline: microphone -> Urdu speech-to-text -> rules -> verdict -> end call. The last step already exists (call cutter plus auto-cut test from chunk 5).

## 4. What is not proven yet

- How well Urdu speech-to-text works on call audio played through a speaker (volume, echo, background noise).
- Whether other phones or Android versions behave the same. Silencing depends on device and source, so this phone's result is not a universal guarantee.
- The gate measured audio levels; it did not formally separate the caller's voice from room noise. The levels and peaks during the call indicate real audio, and this is enough to proceed.

## 5. Questions for the group

1. **Approve the path?** Proceed with pipeline integration using `VOICE_RECOGNITION` + speakerphone for the demo: yes or no.
2. **Which speech-to-text?** It must run offline, in memory only, with no new network access. Options: Android's on-device `SpeechRecognizer`, Vosk, or another Urdu-capable engine. This decides the dependencies, so it needs a group decision.
3. **Accessibility code:** remove `VoxAccessibilityService` (recommended), or keep it disabled in the repo as a debug tool?
4. **Demo script:** a 20-40 s scripted Urdu scam call, real SIM call, speaker on. Who plays the caller, and who writes the script?
5. **Order of work:** speech-to-text first, or wiring the existing rules/verdict first?

## 6. Recommendation

Take the yes: move to pipeline integration now. Remove the accessibility experiment after this decision, keep the mic gate as the regression test, and settle question 2 (STT engine) first because it controls the dependency list.
