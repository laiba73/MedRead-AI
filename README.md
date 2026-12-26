<p align="center">
  <img src="docs/logo.png" alt="MedRead AI logo: a two-tone medicine capsule with reading lines inside four scan brackets, on a black badge with a yellow border" width="160">
</p>

# MedRead AI

**A 100% offline Android medicine-name and expiry-date reader for blind and low-vision users.**

Sole contributor: **Laiba** ([@laiba73](https://github.com/laiba73)).

MedRead AI points the phone camera at a medicine box, reads the printed medicine name and expiry date
on the device, and speaks the result in clear English. It never uses the internet, never saves photos,
never asks for an account, and never tells anyone that a medicine is "safe" or "good to take".

> MedRead AI is an accessibility reading aid, not a medical device and not a pharmacist. It reports what
> it can read on the package and explicitly asks the user to confirm with a pharmacist.

The refined product prompt / specification this app was built from is in [`PROMPT.md`](PROMPT.md).

---

## Problem Statement

Blind and low-vision people cannot reliably read the small print on medicine packaging. Expiry dates are
often stamped in tiny, low-contrast text, mixed with batch numbers, manufacturing dates, prices and
manufacturer details. Asking someone else is not always possible, and cloud-based "scan and read" apps
fail in the places where they are needed most: no connectivity, no data, or no trust in uploading photos
of personal medicine.

MedRead AI solves a deliberately narrow, safety-critical problem **entirely on the phone**:

1. Find the printed **medicine name**.
2. Find the printed **expiry date**, only when it is clearly labelled (EXP, Expiry, Exp. Date, Use Before,
   etc.).
3. Say whether the printed expiry date has already passed, or say plainly that it cannot be read safely.
4. Do all of this with **no internet permission**, **no servers**, **no analytics** and **no photo storage**,
   using large high-contrast visuals, TalkBack labels, vibration, spoken output and hands-free voice commands.

---

## What the App Does

- **Full-screen back camera preview** showing only the camera and one large high-contrast status label:
  **Listening**, **Scanning**, or **Speaking**.
- **Two hands-free triggers**:
  - Continuous offline voice-command listening powered by a **bundled Vosk model** (`vosk-model-small-en-us`
    in `app/src/main/assets/model-en-us`). It starts automatically in the foreground once both camera and
    microphone permissions are granted and stops immediately when the app is minimised or closed.
  - A **tap anywhere on the camera preview** works as a backup to start a scan, cancel a scan, or silence
    speech.
- **Launch greeting**: once permissions are granted, the app says `"MedRead is ready. Say Scan."`
- **Strict state machine**: `IDLE -> SCANNING -> SPEAKING -> IDLE`.
  - Only an explicit trigger (voice `"scan"` / `"start scan"` / `"start scanning"` or a tap) starts a scan.
  - Commands received while a scan is running (except `"stop"`) and duplicate results within 1.5 seconds
    are ignored.
  - While the app is speaking (including short prompts like the launch greeting), only `"stop"` is accepted
    so the app cannot hear its own voice. No spoken message contains the word `"stop"`. All commands resume
    shortly (600 ms) after speech ends, fails, or is cancelled.
  - TalkBack coexistence: the live status label does not use `liveRegion` (so TalkBack does not talk over
    MedRead's voice), TalkBack speech is interrupted before MedRead speaks, and `USAGE_ASSISTANCE_ACCESSIBILITY`
    playback pauses voice command acceptance so TalkBack cannot trigger commands.
  - Permission needs are announced aloud; Android's permission dialog may need TalkBack or help the first time.
- **Multi-frame stability**: the app captures and analyses consecutive sharp frames and only accepts OCR
  when **2 consecutive sharp frames agree** on the expiry date. Blurry, dark, over-exposed or low-confidence
  frames are rejected and reset the streak.
- **Spoken results** (exact wording):
  - Clear detection: `"Possible medicine name: [Name]. Expiry date: [Date]."`
  - Expired: urgent vibration + `"Warning! This medicine is expired. Do not use it."`
  - Not expired: `"The printed expiry date has not passed. Please confirm with a pharmacist."`
  - Blurry / missing / conflicting expiry or name: `"I cannot read this safely. Turn the box or ask someone."`
- **Strictly offline text-to-speech**: only an installed English voice with
  `Voice.isNetworkConnectionRequired == false` is selected. If none exists, the app never falls back to a
  potentially online voice; instead it shows a TalkBack-readable notice and vibrates.
- **Custom MedRead AI logo**: an original two-tone medicine capsule with black "reading lines", framed by
  four scan brackets, on a black badge with the app's yellow outline. It is used for the adaptive and legacy
  launcher icons and appears on the permission screen. Source assets:
  [`docs/logo.svg`](docs/logo.svg) and [`docs/logo.png`](docs/logo.png).

### What the App Never Does

- No dosage instructions, no medical advice, no treatment suggestions.
- Never calls any medicine "safe", "good to take", "fine to use" or equivalent.
- No photo, frame or OCR text is written to storage or uploaded; frames live only in memory for the
  duration of analysis and are then closed (`ImageProxy.close()`). There is no `ImageCapture` use case.
- No accounts, logins, analytics, ads, crash reporters or telemetry.
- No hardcoded demo medicines or fake results.
- No `android.permission.INTERNET` or `android.permission.ACCESS_NETWORK_STATE` in the merged manifest or
  the APK. The main manifest declares both with `tools:node="remove"` so that they are stripped even if a
  library tries to add them, and CI fails the build if either ever appears.

---

## Offline Architecture

Every runtime capability is on-device. The only network use anywhere in the project is Gradle downloading
build dependencies on the developer/CI machine; the installed app has no network permission at all.

| Layer | Technology | Why it is offline |
|---|---|---|
| Camera preview + frame source | **CameraX** `Preview` + `ImageAnalysis` (`STRATEGY_KEEP_ONLY_LATEST`, YUV 420) | Local camera only; no `ImageCapture` / no file output |
| Frame quality gate | Pure Kotlin `FrameQualityAnalyzer` (Laplacian variance + luma bounds) | CPU-only, in memory |
| OCR | **ML Kit Text Recognition v2 – Latin, bundled** `com.google.mlkit:text-recognition:16.0.0` | The AAR packages `assets/mlkit-google-ocr-models/...` and `libmlkit_google_ocr_pipeline.so`; no Play Services model download is used |
| Parsing & safety logic | Pure Kotlin `MedicineParser`, `ScanAccumulator`, `ScanStateMachine`, `VoiceCommandParser`, `ResultMessages` | No Android dependency, fully unit-tested on the JVM |
| Text-to-speech | Android native `TextToSpeech` strictly requiring an installed **offline English voice** (`Voice.isNetworkConnectionRequired == false`) | Never falls back to a network voice; shows a TalkBack-readable notice and vibrates when missing |
| Voice commands | **Vosk** (`com.alphacephei:vosk-android:0.3.75@aar` + `jna:5.18.1@aar`) with bundled `vosk-model-small-en-us` in `app/src/main/assets/model-en-us` | Unpacked locally by `StorageService` on first launch; grammar restricted to the 7 commands plus `[unk]`; no Android `SpeechRecognizer`, no language-pack downloads |
| Vibration | Android `Vibrator` / `VibratorManager` | Local hardware |
| UI | Jetpack Compose + Material 3 | Local rendering |

### Scan Pipeline

1. **Trigger** – voice command `Scan`/`Read`, the **Scan** button, or a tap on the preview moves the
   state machine `IDLE -> SCANNING`, vibrates briefly and speaks `"Scanning"`.
2. **Frame quality** – each CameraX frame is checked for mean brightness (25–240) and sharpness
   (Laplacian variance >= 40). Rejected frames reset the stability streak.
3. **On-device OCR** – a sharp frame is passed to the bundled ML Kit recognizer. Only one OCR request
   runs at a time. If ML Kit reports line confidences, their average must be >= 0.55 or the frame is
   rejected; if no usable confidence is reported (`0` / unavailable), the sharpness gate, conservative
   parser and two-frame rule still apply.
4. **Parsing** – `MedicineParser` extracts:
   - **Expiry** only from lines clearly associated with anchors such as `EXP`, `EXP.`, `EXPIRY`, `EXPIRY DATE`,
     `EXP. DATE`, `EXP DATE`, `USE BEFORE`, `USE BY`, `BEST BEFORE`, `VALID UNTIL`, `VALID TILL`.
     Supported formats: `MM/YYYY`, `MM/YY`, `MMM YYYY` (e.g. `Jan 2027`), `DD/MM/YYYY`.
     A month-only date is valid until the **last day of that month**.
   - Explicitly **ignored**: `MFG`/`MFD`/`Manufactured`, `LOT`/`Batch`/`B.No`, `MRP`/price numbers and similar
     non-expiry fields.
   - **Medicine name**: the first credible product-name line (letter-based, not a label, not a date, not a
     manufacturer/marketing/instruction line).
   - **Conflicts**: two different expiry dates (in one frame or across frames) or an expiry date without a
     credible name are treated as unsafe, never guessed.
5. **Two-frame stability** – the first valid sharp frame is held as pending. A second **consecutive** valid
   frame must produce the same expiry validity date; then the scan is accepted. Missing expiry / missing
   name after two consecutive good frames is unsafe; one bad frame resets the streak.
6. **Result** – the state moves `SCANNING -> SPEAKING`, the result is spoken once with
   `QUEUE_FLUSH`, the expired case also triggers the urgent vibration pattern, and TTS completion moves the
   state back to `SPEAKING -> IDLE`.
7. **Timeout / Stop** – after 10 seconds without an accepted result the scan ends as unsafe (never guesses).
   `Stop` or a tap during scanning cancels the session and any late OCR callback for that session id is
   discarded. A tap or `Stop` during speech silences TTS immediately.

### Robustness Details

- A monotonically increasing **scan session id** guards against stale OCR callbacks from a cancelled or
  timed-out scan.
- TTS completion is guarded by a matching **utterance id**, `onStop`/`onError` callbacks, and safety
  timeouts (20 seconds completing, 10 seconds transient), so the app never stays locked in `SPEAKING`.
- Vosk listening recreates the `Recognizer` from the already-loaded `Model` on each session (clearing
  stale partial audio), ignores callbacks from stopped `SpeechService` instances, monitors
  `AudioRecordingCallback` silencing (API 29+) and recovers automatically from microphone errors and audio
  interruptions with bounded backoff (500 ms to 3 s).
- Microphone permission loss (`SecurityException`) stops listening cleanly without looping, shows a
  TalkBack-readable notice, and keeps tap-anywhere scanning working.

### Permissions

The **complete** permission set of the merged manifest and the built APK (verified by CI):

| Permission | Type | Purpose / origin |
|---|---|---|
| `android.permission.CAMERA` | Dangerous (runtime) | Read the medicine box with the camera. Requested on first launch with a TalkBack-accessible rationale screen. |
| `android.permission.RECORD_AUDIO` | Dangerous (runtime) | Hands-free offline voice commands. Requested together with camera; denial falls back to tap/button control. |
| `android.permission.VIBRATE` | Normal | "Scanning" feedback and the urgent expired warning pattern. |
| `com.medread.ai.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | App-signature self-permission | Added automatically by AndroidX Core 1.13 for non-exported runtime broadcast receivers. Only the app itself can hold it. |

`android.permission.INTERNET` and `android.permission.ACCESS_NETWORK_STATE` are **not** part of the app's
permissions. `app/src/main/AndroidManifest.xml` declares both with `tools:node="remove"` so the manifest
merger strips them even if a library manifest declares them. CI fails if either appears in any merged
manifest or in the built APK, and also fails if any permission outside the reviewed set above appears.
No permission in the app's manifest grants network access, and no networking library or API is used.

---

## Voice Commands

Voice listening runs automatically in the foreground after **both** camera and microphone permissions are
granted, and stops immediately when the app is minimised or closed. The Vosk grammar is restricted strictly
to the seven phrases below plus `"[unk]"`:

| Spoken command | Accepted phrases | Action |
|---|---|---|
| Scan | `"scan"`, `"start scan"`, `"start scanning"` | Same as tapping the preview. Ignored while scanning, speaking, or in cooldown. |
| Repeat | `"repeat"` | Replays the last result. Ignored while scanning, speaking, or in cooldown. |
| Torch on | `"torch on"` | Turns the back camera torch on. Ignored while scanning, speaking, or in cooldown. |
| Torch off | `"torch off"` | Turns the back camera torch off. Ignored while scanning, speaking, or in cooldown. |
| Stop | `"stop"` | Cancels an active scan or silences speech immediately; returns to `IDLE` (`Listening`). |

Backup control: tap anywhere on the camera preview to start a scan, cancel a scan, or silence speech.

---

## APK Build & Offline Test Steps

### Prerequisites

- JDK 17
- Android SDK Platform 34 and Build-Tools 34.0.0 (`ANDROID_HOME` / `ANDROID_SDK_ROOT` set, **or** let
  Android Studio manage it)
- No Android Studio is required for command-line builds. The Gradle wrapper (Gradle 8.9) is committed.

### Build and test locally

```bash
# from the repository root
./gradlew test            # JVM unit tests for the pure Kotlin core (parser, accumulator, state machine, voice, frame quality)
./gradlew assembleDebug   # builds the offline debug APK
```

APK output path:

```
app/build/outputs/apk/debug/app-debug.apk
```

Useful checks:

```bash
# 1) Merged manifest must not contain INTERNET
find app/build/intermediates -name AndroidManifest.xml -path '*merged*'
grep -R "android.permission.INTERNET" app/build/intermediates/merged_manifest* || echo "INTERNET absent"

# 2) Built APK permissions
"$ANDROID_HOME"/build-tools/34.0.0/aapt2 dump permissions app/build/outputs/apk/debug/app-debug.apk

# 3) Bundled offline OCR and Vosk model are inside the APK
unzip -l app/build/outputs/apk/debug/app-debug.apk | grep -E 'libmlkit_google_ocr_pipeline|mlkit-google-ocr-models|model-en-us/(uuid|am/final\.mdl|conf/model\.conf|graph/Gr\.fst|ivector/final\.ie)|libvosk\.so'

# 4) Install on a connected device
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### CI (GitHub Actions)

[`.github/workflows/build-apk.yml`](.github/workflows/build-apk.yml) runs on every push to `main` and on
pull requests:

1. JDK 17 + Gradle setup, `./gradlew test` (JVM unit tests across 11 test classes, run for both debug and
   release unit-test tasks).
2. `./gradlew assembleDebug`.
3. Fails if `android.permission.INTERNET` or `android.permission.ACCESS_NETWORK_STATE` appears in
   **any merged manifest**, or if any permission outside the reviewed set (CAMERA, RECORD_AUDIO, VIBRATE,
   the app's dynamic-receiver self-permission) is present.
4. Fails if app source contains network API usage, or if `aapt2 dump permissions` on the built APK lists
   `android.permission.INTERNET`, `android.permission.ACCESS_NETWORK_STATE`, or any permission outside
   the reviewed set.
5. Verifies both the bundled ML Kit OCR native library/model assets (`libmlkit_google_ocr_pipeline.so`,
   `assets/mlkit-google-ocr-models/...`) and the bundled Vosk model + native library (`model-en-us/uuid`,
   `am/final.mdl`, `conf/model.conf`, `graph/Gr.fst`, `graph/HCLr.fst`, `ivector/final.ie`, `libvosk.so`)
   are packaged inside the APK.
6. Uploads the APK as the `MedRead-AI-debug-apk` workflow artifact (plus unit test reports).
7. Runs a separate **`emulator-smoke`** job that boots an Android 14 (API 34, `x86_64`) emulator, installs the
   built debug APK, and exercises three phases: cold first launch (permission screen), main screen with
   camera + microphone permissions granted, and tapping the preview centre to start a scan. Each phase must
   leave the app process alive, keep `MainActivity` as the resumed activity, and produce **no**
   `FATAL EXCEPTION` in logcat or the crash buffer (and no ANR). Logcats, crash buffers, activity dumps and
   screenshots are uploaded as the `MedRead-AI-emulator-diagnostics` artifact even when the job fails.

The expected debug APK is larger than a typical app (around 100 MB+) because both the offline ML Kit OCR
model and the offline Vosk English speech model (`vosk-model-small-en-us`) are bundled inside it.

Download it from **Actions -> Build APK -> latest run -> Artifacts**.

### Offline test steps on an Android phone

These steps are the intended acceptance test. See [Limitations](#limitations) for what has and has not
been exercised on physical hardware in this repository's history.

1. Download `MedRead-AI-debug-apk` from the latest green **Build APK** workflow run.
2. Install `app-debug.apk` on the phone (allow "Install unknown apps" for your file manager or use
   `adb install -r app-debug.apk`).
3. **Before first launch**, turn on **Airplane Mode** and turn **Wi-Fi off**. Keep it off for the whole
   test. (The app cannot use the network even if you leave it on, because it has no INTERNET permission.)
4. Open **MedRead AI**. Confirm the permission screen explains Camera / Microphone / Offline and announces
   that Android's permission dialog may need TalkBack or help the first time.
5. Tap **Continue** and grant **Camera** and **Microphone** (or deny Microphone to test the graceful
   fallback: a TalkBack-readable notice explains microphone permission is needed, and tapping the screen
   still works).
6. Once both permissions are granted, wait a moment on first launch for the bundled Vosk model to unpack.
   The app should say `"MedRead is ready. Say Scan."` and show the large status **Listening**.
   (If the phone has no offline English TTS voice installed, the app refuses to use a network voice, shows a
   TalkBack-readable notice, and vibrates distinctly.)
7. With Airplane Mode on, say **"Scan"**, **"Start scan"**, or **"Start scanning"**. Expected: brief
   vibration, status changes to **Scanning**, and TTS says *"Scanning"*.
8. Point the camera steadily at a clearly printed medicine box with a visible `EXP` / `Expiry` / `Use Before`
   date. Hold still for about a second so two sharp frames can be captured.
9. Expected spoken output (status shows **Speaking**, then returns to **Listening**):
   - readable + future date: *"Possible medicine name: [Name]. Expiry date: [Date]."* then
     *"The printed expiry date has not passed. Please confirm with a pharmacist."*
   - readable + past date: urgent vibration + *"Warning! This medicine is expired. Do not use it."*
   - blurry, missing, or contradictory dates: *"I cannot read this safely. Turn the box or ask someone."*
10. Say **"Repeat"** – the last result is spoken again. Say **"Stop"** while it speaks – speech and any
    vibration stop immediately and status returns to **Listening**.
11. Confirm the app does **not** trigger commands from its own spoken output, and test with **TalkBack** on
    to verify both voices do not talk over each other and TalkBack speech does not trigger commands.
12. Tap anywhere on the camera preview – a scan starts immediately. Tap again while scanning – the scan is
    cancelled. Tap while a result is speaking – speech stops immediately.
13. Say **"Torch on"** / **"Torch off"**. If the phone has no flash the app says the torch is unavailable.
14. Minimise or close the app and confirm the Android microphone indicator turns off immediately.
15. Confirm in Android **Settings -> Apps -> MedRead AI -> Permissions** that only Camera and Microphone (and
    no Internet-related entries) are requested, and that no photos appear in any gallery or app storage.

### Offline guarantee verification (automated)

The workflow asserts all of the following on every push:

- `grep 'android.permission.INTERNET'` finds nothing in every merged manifest under
  `app/build/intermediates/**/merged*/**/AndroidManifest.xml`, and
  `grep 'android.permission.ACCESS_NETWORK_STATE'` finds nothing there either; the permission list is also
  checked against the reviewed set above.
- `aapt2 dump permissions app-debug.apk` output does not contain `android.permission.INTERNET` or
  `android.permission.ACCESS_NETWORK_STATE`, and only lists permissions from the reviewed set
  (`CAMERA`, `RECORD_AUDIO`, `VIBRATE`, and
  `com.medread.ai.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`).
- `app-debug.apk` contains `lib/*/libmlkit_google_ocr_pipeline.so`, `assets/mlkit-google-ocr-models/...`,
  `lib/*/libvosk.so`, and `assets/model-en-us/...` so both OCR and voice recognition work without any
  runtime download.
- The app's source tree contains no HTTP client / network API usage (`INTERNET` is never requested).

---

## Limitations

Be aware of these real-world constraints; the app is designed to fail **safe**, not to guess.

- **Real-phone voice verification is still required.** Vosk voice recognition, real microphone acoustics,
  echo rejection during TTS, audio-interruption recovery, offline TTS voice availability, camera
  autofocus/exposure, OCR accuracy on printed medicine boxes, torch hardware, vibration feel, and TalkBack
  interaction cannot be fully verified by JVM unit tests or a headless emulator (`-noaudio`).
- **Bundled model size**: bundling both the ML Kit Latin OCR model and `vosk-model-small-en-us` increases
  APK size compared with unbundled, network-downloaded recognition. This is the deliberate cost of fully
  offline operation.
- **English only**: OCR is the Latin script model, and speech output / commands target English (`en-US`).
- **Printed text only**: the parser works on OCR text lines from visible packaging. Very small, curved,
  embossed, faded, dot-matrix or reflective dates may not be readable; the app reports that it cannot read
  safely rather than guessing.
- **Expiry formats**: supported formats are `MM/YYYY`, `MM/YY`, `MMM YYYY` and `DD/MM/YYYY` associated with
  an expiry anchor. Other formats, bare numbers, or dates split across distant lines may be rejected.
- **Month-only dates** are treated as valid through the last day of that month.
- **Medicine name heuristic**: the name is chosen by layout/pattern heuristics from OCR lines. It is spoken
  as *"Possible medicine name"* precisely because it can be wrong on unusually formatted packages.
- **Offline TTS voice availability depends on the phone**: Android does not allow an app to install a TTS
  voice silently. Speech recognition is fully bundled via Vosk, but if the device has no offline English
  TTS voice installed, MedRead refuses to use a network voice, shows a TalkBack-readable notice, and
  vibrates instead.
- **First-time permission dialog**: Android's system permission prompt may need TalkBack or sighted help
  the first time.
- **Not a medical device**: readings are informational only. Always confirm with a pharmacist or clinician.
- **Release signing**: only a debug APK is produced. A production release would need its own signing key
  kept outside the repository.

---

## Libraries Used

Versions are pinned in [`gradle/libs.versions.toml`](gradle/libs.versions.toml).

| Library | Version | License | Use |
|---|---|---|---|
| Android Gradle Plugin | 8.7.2 | Apache-2.0 | Android build |
| Kotlin (Android + Compose compiler plugin) | 2.0.21 | Apache-2.0 | Language, Compose compiler |
| Gradle wrapper | 8.9 | Apache-2.0 | Reproducible build |
| `androidx.core:core-ktx` | 1.13.1 | Apache-2.0 | Android KTX |
| `androidx.activity:activity-compose` | 1.9.3 | Apache-2.0 | Compose entry point, edge-to-edge, permission launcher |
| `androidx.lifecycle:lifecycle-runtime-compose`, `lifecycle-viewmodel-ktx` | 2.8.7 | Apache-2.0 | Lifecycle-aware state collection, `AndroidViewModel` |
| Compose BOM + `ui`, `ui-graphics`, `foundation`, `material3`, `ui-tooling` | 2024.10.01 | Apache-2.0 | Declarative high-contrast UI |
| `androidx.camera:camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-view` | 1.3.4 | Apache-2.0 | Camera preview, torch, YUV frame analysis |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android` | 1.9.0 | Apache-2.0 | Scan timeout, TTS timeout, speech restart scheduling |
| `com.google.mlkit:text-recognition` (bundled Latin) | 16.0.0 | Google ML Kit Terms of Service (proprietary SDK) | On-device OCR with bundled model + native pipeline |
| `com.alphacephei:vosk-android` (`@aar`) | 0.3.75 | Apache-2.0 | Bundled offline speech recognition (`vosk-model-small-en-us`) |
| `net.java.dev.jna:jna` (`@aar`) | 5.18.1 | Apache-2.0 / LGPL-2.1 | Native bindings required by Vosk |
| `junit:junit` | 4.13.2 | Eclipse Public License 1.0 | Pure JVM unit tests |

No networking library (OkHttp, Retrofit, Ktor, Volley, etc.) is included. No analytics, crash-reporting or
advertising SDKs are included. Android's built-in `TextToSpeech` (offline voices only), `Vibrator`/
`VibratorManager`, `AudioManager` callbacks, and Compose APIs are used directly. Android `SpeechRecognizer`
is not used.

---

## Project Structure

```
.
├── .github/
│   ├── workflows/build-apk.yml            # CI: test, build, offline checks, emulator smoke test, artifact upload
│   └── scripts/emulator-smoke.sh          # API 34 emulator launch + scan crash smoke test
├── docs/
│   ├── logo.png                           # Rendered MedRead AI logo (1024x1024)
│   └── logo.svg                           # Vector source of the custom MedRead AI logo
├── PROMPT.md                              # Refined prompt / specification used to build MedRead AI
├── README.md
├── LICENSE                                # MIT (Copyright (c) 2026 Laiba)
├── settings.gradle.kts / build.gradle.kts / gradle.properties
├── gradle/libs.versions.toml
├── gradlew / gradlew.bat / gradle/wrapper/
└── app/
    ├── build.gradle.kts
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml        # CAMERA, RECORD_AUDIO, VIBRATE only; INTERNET removed
        │   ├── assets/model-en-us/        # Bundled vosk-model-small-en-us (uuid, am, conf, graph, ivector)
        │   ├── java/com/medread/ai/
        │   │   ├── MainActivity.kt
        │   │   ├── MedReadViewModel.kt    # state machine owner, OCR pipeline, scan session lifecycle
        │   │   ├── SpeechController.kt    # strictly offline TTS voice selection + TalkBack/audio focus
        │   │   ├── VosKVoiceController.kt # bundled Vosk offline recognition loop + interruption recovery
        │   │   ├── ui/MedReadApp.kt       # permission gate, camera + large Listening/Scanning/Speaking status
        │   │   ├── ui/CameraPreview.kt    # CameraX Preview + ImageAnalysis, TorchController bridge
        │   │   ├── ui/Theme.kt            # black / yellow / white high-contrast Material 3 theme
        │   │   └── core/                  # pure Kotlin, Android-free, unit-tested
        │   │       ├── MedicineParser.kt
        │   │       ├── ScanAccumulator.kt
        │   │       ├── ScanStateMachine.kt
        │   │       ├── ListeningState.kt
        │   │       ├── VoiceCommandParser.kt
        │   │       ├── VoiceCommandDeduper.kt
        │   │       ├── VoiceCommandGate.kt
        │   │       ├── VoskGrammar.kt
        │   │       ├── VoskHypothesis.kt
        │   │       ├── ResultMessages.kt
        │   │       ├── FrameQuality.kt
        │   │       └── VoiceSetupMessages.kt
        │   └── res/                       # strings, theme, custom MedRead AI launcher/badge logo vectors
        └── test/java/com/medread/ai/core/ # 11 JUnit test classes
```

---

## Unit Tests

The safety-critical logic lives in the pure Kotlin `core` package and is covered by JUnit tests:

| Test class | Focus |
|---|---|
| `MedicineParserTest` | Expiry anchors, formats (`MM/YYYY`, `MM/YY`, `MMM YYYY`, `DD/MM/YYYY`), month-end validity, ignoring MFG/LOT/MRP, conflicts, missing expiry/name, medicine-name heuristics |
| `ScanAccumulatorTest` | Two consecutive sharp frames required, blur/low-confidence rejection resets streak, agreement/conflict across frames, missing expiry/name after two frames, timeout decision |
| `ScanStateMachineTest` | `IDLE -> SCANNING -> SPEAKING -> IDLE`, anti-spam, Stop from every state, tap semantics, Repeat rules |
| `ListeningStateTrackerTest` | Foreground + both-permissions listen guard, transient/completing speech gating, cooldown resume, gate-before-deduper, TalkBack block/cooldown, `Listening`/`Scanning`/`Speaking` status |
| `VoiceCommandParserTest` | Exact whole-utterance matching for the 7 accepted commands, normalization, rejecting partial sentences and spoken output |
| `VoiceCommandDeduperTest` | Duplicate suppression inside 1.5 s window, reset, clock regression |
| `VoiceCommandGateTest` | Idle/Scanning/Speaking/transient-speech/cooldown/TalkBack command gating |
| `VoskGrammarTest` | Grammar JSON contains exactly the 7 commands plus `"[unk]"` and matches `VoiceCommandParser` |
| `VoskHypothesisTest` | Extracting `"text"` from Vosk JSON hypotheses |
| `ResultMessagesTest` | Exact spoken strings, expired vs not-expired wording, unsafe message, never saying "safe", and no spoken message contains `"stop"` |
| `FrameQualityTest` | Blur/Laplacian variance, dark/bright frames, stride handling |

Run them with:

```bash
./gradlew test
```

---

## AI Tools Used

- **OpenCode** with a large language model (DeepSeek V4.1 Flash in this session) was used as a coding
  assistant to help draft the refined specification, scaffold the Gradle/Android project, implement the
  Kotlin/Compose code, write the JUnit tests, author this README and CI workflow, and iterate on build
  failures.
- AI-generated code and documentation were reviewed and verified through the repository's automated tests
  and CI build. No AI service is used at app runtime; MedRead AI contains no network code and no API keys.

---

## Contributor

**Laiba** ([@laiba73](https://github.com/laiba73)) is the sole contributor to this repository.

---

## License

MIT — see [`LICENSE`](LICENSE). Copyright (c) 2026 Laiba.

**Safety reminder:** MedRead AI only reads printed packaging text and reports what it sees. It is not a
substitute for a pharmacist or doctor. If the result is unclear, conflicting, or unexpected, do not use the
medicine based on the app alone.
