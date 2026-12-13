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

## Accessibility service (part of the product flow)

`VoxAccessibilityService` is now part of the product flow: on this phone it is the only way the app can hear call audio. Android silences a normal app's microphone during a call; with audio source `VOICE_RECOGNITION` the audio is audible on speakerphone only while this service is enabled, and it stops again when the service is switched off.

It still reads no screen content. `canRetrieveWindowContent="false"` is set, and `onAccessibilityEvent` and `onInterrupt` are empty, so nothing from the screen is ever read, stored or logged. Accessibility is a powerful permission, so this stays in the threat model: the app asks for it only to get call audio.

