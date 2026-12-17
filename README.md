# VoxTrap

VoxTrap is an Android app that listens to calls on-device, converts Urdu speech to
text, and detects OTP and payment scam calls. It scores the transcript with rules,
warns on suspicious calls, and ends the call when it detects a scam. Nothing leaves
the phone: the app has no `INTERNET` permission and no networking code.

Full write-up: `docs/VoxTrap_Final_Documentation.pdf` (Markdown version alongside it).

## Repository layout

| Folder | Contents |
|---|---|
| `android/` | Android Studio project (`com.example.voxtrap`, Kotlin + Jetpack Compose) |
| `android/third_party/whisper.cpp/` | Vendored speech-to-text native source (built by CMake) |
| `rules/` | 77 scam rules (`rules.json` used by the app, `rules.csv` for reading, `test_vectors.json`) |
| `scripts/` | Laptop prototype and test tools (`test_whisper.py`, `scripts/stt/`) |
| `results/` | Prototype STT timing and scoring tables |
| `docs/` | Final documentation, diagrams, and measurement reports |

`data/` is confidential and is not part of the repository.

## Build and run the Android app

1. Open the `android/` folder in Android Studio. Use Android SDK 37,
   NDK `28.2.13676358` and CMake `3.22.1` (Gradle provisions JDK 25 itself).
   The first Gradle sync also builds the native whisper library from
   `android/third_party/whisper.cpp` for `arm64-v8a`.
2. Build and install the app on the test phone (Android 11 / API 30, arm64).
3. Push the speech model to the app's external files folder:

   ```powershell
   adb push ggml-small-q5_1.bin /sdcard/Android/data/com.example.voxtrap/files/
   ```

   The model file is not stored in this repository.
4. On the phone, grant the runtime permissions, enable **VoxTrap** under
   Settings > Accessibility, and keep the phone on speakerphone during calls.
   The accessibility service is required to capture call audio; it reads no
   screen content.

## Prototype scripts (laptop)

Score a transcript with the same rules the app uses:

```powershell
python scripts/test_whisper.py --text path\to\transcript.txt
```

Scoring stored STT outputs:

```powershell
python scripts/stt/score_outputs.py
```

Running Whisper on audio requires `whisper-cli` and model files, which are not
committed. See `scripts/stt/setup.md`.
