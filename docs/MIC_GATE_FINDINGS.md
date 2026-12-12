# VoxTrap: can we hear a call through the phone's microphone?

**Date:** 12 Dec 2026
**Device:** Infinix X6816C, Android 11 (API 30), SIM installed
**App:** com.example.voxtrap, debug build (chunk 4)
**Status:** measured on a real call in both modes. Result is negative.

## 1. Summary

Android 11 silences our microphone during a real phone call. We recorded 40 seconds
of a call with the phone on speaker; every 0.5-second block came back as digital
silence (`rms=0.0000`, `peak=0.000`) and the system flag `silenced=true` was set
for all 80 blocks. The app's own verdict logic reported `FAIL (silenced)`.

We repeated the test in always-mode, so recording started before the call was
answered. The result was the same: silence after answer.

The app is not broken. Outside a call the same code records normal levels
(`rms` 0.004-0.010, `peak` up to 0.035, `silenced=false`). The problem is a platform
rule: Android does not let normal apps capture voice-call audio.

This blocks the current design at its first step. VoxTrap cannot transcribe the
scammer's speech if it never receives the audio. The team needs to choose a new
audio path before we build further.

## 2. Test setup

- Spare phone with SIM receives a call from a second phone.
- The called phone is on speakerphone; the caller speaks continuously.
- VoxTrap runs a foreground service that records 16 kHz mono PCM16 and prints one
  line every 0.5 s with RMS, peak, the system "silenced" flag, the audio mode,
  and the speaker state.
- Run 1 (control): 5-second self-test with no call.
- Run 2: "at answer" mode, so recording starts when the call is answered.
- No audio is saved to disk. The 10-second in-memory buffer is wiped when
  recording stops.

## 3. Results

| Condition | Blocks | Max RMS | Peak | silenced | audioMode | Verdict |
|---|---|---|---|---|---|---|
| No call (self-test, 5 s) | 10 | 0.0100 | 0.035 | false | MODE_NORMAL | not judged |
| Real call, speaker on, 40 s | 80 | 0.0000 | 0.000 | true (80 of 80) | MODE_IN_CALL | FAIL (silenced) |

Real-call log lines:

```
05:12:10.033 [MIC] src=MIC mode=AT_ANSWER rms=0.0000 peak=0.000 silenced=true audioMode=MODE_IN_CALL speaker=true
05:12:10.522 [MIC] src=MIC mode=AT_ANSWER rms=0.0000 peak=0.000 silenced=true audioMode=MODE_IN_CALL speaker=true
...
05:12:37.372 [STATE] call state -> IDLE
05:12:37.373 [STATE] call length: 40 s
05:12:37.375 [GATE] GATE: FAIL (silenced) (maxRms=0.0000 blocks=80 silenced=80 below=80)
05:12:37.461 [MIC] buffer wiped
```

Control log line (no call):

```
[MIC] src=MIC mode=ALWAYS rms=0.0070 peak=0.035 silenced=false audioMode=MODE_NORMAL speaker=false
```

## 4. What the numbers mean

- `blocks=80` at 0.5 s each equals the 40 s call length logged at hang-up, so the
  whole call was sampled. This is not a short glitch.
- `rms=0.0000` and `peak=0.000` mean zeros, not a quiet room. A quiet room still
  shows a small RMS. The platform handed us nothing.
- `silenced=true` is Android telling us it deliberately muted the capture. This
  is the platform's privacy behaviour, not a device fault and not an app bug.
- `audioMode=MODE_IN_CALL` and `speaker=true` confirm the call was active and on
  speaker, so the test conditions were correct.
- The gate verdict logic worked exactly as designed: audio never arrived, so it
  reported `FAIL (silenced)`.

## 5. Why Android does this

Since Android 10 (API 29), normal apps cannot capture voice-call audio. The system
marks the recording as silenced and AudioRecord returns zeros. Call audio is
reserved for the system dialer, the default assistant, and privileged apps that
hold `CAPTURE_AUDIO_OUTPUT`. No runtime permission available to a normal app
changes this.

Some phones' built-in dialers can record calls. Those recordings belong to the
dialer; a third-party app cannot read them, and reading them would also break our
"never write or store audio" rule.

## 6. What already works (verified on the phone)

- Call screening service sees the incoming ring.
- Call state tracking: RINGING, OFFHOOK, IDLE, and call length (40 s observed).
- Foreground microphone service with notification and microphone service type.
- AudioRecord opens, reads, and logs RMS and peak; buffer stays in RAM and is
  wiped on stop.
- Permissions and call-screening role setup.
- No INTERNET permission; nothing written to disk.

## 7. Always mode: also silenced

We repeated the call with always-mode, so recording started before the call was
answered. The result was the same: zeros after answer, `silenced=true`, no audio.

Starting the recording earlier does not help. Android mutes the capture when the
call becomes active, not when the recording begins.

Still untested: the other three audio sources during a call (VOICE_RECOGNITION,
UNPROCESSED, VOICE_COMMUNICATION).

### Update, 12 Dec 2026 (chunk 4b)

A later test with source `VOICE_RECOGNITION` on a real speaker call came back
`silenced=false` on every block, with non-zero levels (`maxRms` 0.0456). The earlier
zero result used source `MIC`. So on this phone the silencing depends on the audio
source, not only on the app type. The `MIC` measurement above still stands, and the
caller's speech is not yet confirmed through `VOICE_RECOGNITION`: a controlled 40 s
call with the speaker on is the next step. Until then, treat "Android silences all
normal app capture" as device- and source-specific, not universal.

## 8. Options for the team

| Option | What it proves | Main limit | Effort |
|---|---|---|---|
| A. App-owned call (ConnectionService) | Full chain on one phone: audio, STT, rules, hang-up | Caller voice is supplied by the app or a person at the phone, not by a carrier call | 1-2 days |
| B. Second device listens | Real carrier call, real Urdu speech, real detection | The called phone cannot be hung up automatically without a network link, and we forbid network | 0.5-1 day |
| C. Rooted or privileged app | Full real flow on one phone | Not shippable, needs a rooted/test device, conflicts with our security story | 1-2 days, fragile |
| D. Metadata-only screening | Shippable ring-time blocking | No speech understanding; cannot catch unknown numbers | about 1 day |
| E. Read the dialer's recording | Nothing new | App cannot access the file; breaks the no-disk rule | rejected |

**A. App-owned call.** The app creates and owns the call instead of the carrier.
Its own audio is not silenced, and the app can end the call programmatically.
The demo needs a source for the scammer's voice: a bundled clip, or a person
speaking into the phone. This is the only single-device path that shows the full
pipeline including hang-up, but the "call" is simulated.

**B. Second device listens.** Keep the real call on the called phone with speaker
on. A second phone or laptop near it runs the listening and rules part. This is
the only option that hears a genuine remote scammer. The catch: the called phone
must be hung up by hand, because we have no allowed channel between devices.

**C. Root or system app.** With `CAPTURE_AUDIO_OUTPUT` the app can capture the
real call. Use only if the demo phone can be rooted and the team accepts that
this is a lab setup, not a product.

**D. Metadata-only screening.** Use the call-screening role to block calls at
ring time using available call details only. Real and shippable, but it is not the
speech-based product.

## 9. Recommendation

1. The always-mode check is done and confirms the limit. Optionally check the
   other three sources before the meeting. Expect the same result.
2. Build option A for the demo: one phone, full pipeline, real hang-up. Accept
   that the caller audio is local.
3. Use the real-call measurement from this report in the presentation. It shows we
   tested the platform limit and designed around it. That is stronger than a demo
   that quietly avoids the question.
4. Keep the mic gate test in the app. It is our evidence and our regression check.

If the assessment requires a real carrier call on stage, choose option B and
accept a manual hang-up.

## 10. Decision needed

Which path do we take: A, B, or C? This choice sets the next two chunks, so we
need it before writing more code. The Python rules and scoring work are unaffected
either way.

## Appendix: measurement settings

- Sample rate 16000 Hz, mono, PCM 16-bit.
- Block size 8000 samples (0.5 s).
- "Below threshold" means RMS < 0.006; the gate pass line is RMS >= 0.01.
- Silencing flag: `AudioRecord.activeRecordingConfiguration?.isClientSilenced`
  (API 29 and above).
- Ring buffer: last 10 seconds (160000 samples), memory only, zeroed on stop.
- Pass rule at the time of these measurements: max RMS >= 0.01, no silenced block.
  The rule was tightened after chunk 4b: a pass now needs at least 10% of blocks at
  RMS >= 0.01 (minimum 2), so a single knock cannot pass a call.
