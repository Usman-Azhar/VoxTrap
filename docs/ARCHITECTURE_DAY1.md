# VoxTrap — Day 1 architecture (intended flow)

> **DEBUG ONLY: saves audio to app storage for quality testing; disabled in release builds; the product never stores audio.**

Incoming scam calls are checked on the phone itself. No network, no audio saved.

1. Incoming call -> CallScreeningService runs while the phone is ringing.
2. Call state monitor -> notices when the call is answered.
3. Mic recorder -> captures the call audio from the phone's speaker.
4. Speech-to-text -> turns the Urdu speech into text, in memory only.
5. Rules -> score the text for OTP / payment scam phrases.
6. If the score says SCAM -> the app ends the call.

What exists today (Day 1):
- [BUILT] Call screening service skeleton: logs an incoming call and notifies
  CallEvents.listener (ScamScreeningService.kt, CallEventListener.kt, CallEvents.kt).
- [NOT BUILT] Call state monitor (answered detection).
- [NOT BUILT] Microphone recorder / speaker audio capture.
- [NOT BUILT] Speech-to-text.
- [NOT BUILT] On-phone rules scoring.
- [NOT BUILT] Ending the call when a scam is detected.

Nothing is stored on disk: audio and text stay in memory only.

## Accessibility capture (debug experiment)

Accessibility capture is a debug experiment. If used, it must be documented in the threat model because accessibility services are a powerful permission. The test service (`VoxAccessibilityService`) only runs a gate recording to see whether call audio can be heard while a normal foreground-service microphone is silenced. It deliberately has `canRetrieveWindowContent="false"` and keeps `onAccessibilityEvent` and `onInterrupt` empty, so it never reads, stores or logs screen content. It is a test tool, not part of the intended product flow.
