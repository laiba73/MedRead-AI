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

- **Full-screen back camera preview** with a high-contrast black + bright yellow status banner.
- **Three large buttons** at the bottom: **Scan**, **Repeat**, **Torch**, each with a complete TalkBack
  `contentDescription`.
- **Two hands-free triggers**:
  - Continuous offline voice-command listening starts when the app opens in the foreground.
  - A tap **anywhere on the camera preview** starts a scan immediately.
- **Strict state machine**: `IDLE -> SCANNING -> SPEAKING -> IDLE`.
  - Only an explicit trigger (voice "Scan"/"Read", the Scan button, or a tap) starts a scan.
  - The scanner is locked while scanning; a second trigger cannot start another scan.
  - The result is spoken **once**, then the app returns to `IDLE`.
  - Saying **"Stop"** or tapping during scanning/speaking interrupts the scan or speech immediately.
- **Multi-frame stability**: the app captures and analyses consecutive sharp frames and only accepts OCR
  when **2 consecutive sharp frames agree** on the expiry date. Blurry, dark, over-exposed or low-confidence
  frames are rejected and reset the streak.
- **Spoken results** (exact wording):
  - Clear detection: `"Possible medicine name: [Name]. Expiry date: [Date]."`
  - Expired: urgent vibration + `"Warning! This medicine is expired. Do not use it."`
  - Not expired: `"The printed expiry date has not passed. Please confirm with a pharmacist."`
  - Blurry / missing / conflicting expiry or name: `"I cannot read this safely. Turn the box or ask someone."`
- **Offline voice setup guidance**: if an offline English TTS voice or offline speech recognizer is not
  installed, the app shows a persistent, TalkBack-readable notice with step-by-step Android Settings
  instructions and speaks them. Buttons and screen taps keep working regardless.
- **Custom MedRead AI logo**: an original two-tone medicine capsule with black "reading lines", framed by
  four scan brackets, on a black badge with the app's yellow outline. It is used for the adaptive and legacy
  launcher icons and appears in the app's permission screen and status banner. Source assets:
  [`docs/logo.svg`](docs/logo.svg) and [`docs/logo.png`](docs/logo.png).

### What the App Never Does

- No dosage instructions, no medical advice, no treatment suggestions.
- Never calls any medicine "safe", "good to take", "fine to use" or equivalent.
- No photo, frame or OCR text is written to storage or uploaded; frames live only in memory for the
  duration of analysis and are then closed (`ImageProxy.close()`). There is no `ImageCapture` use case.
- No accounts, logins, analytics, ads, crash reporters or telemetry.
- No hardcoded demo medicines or fake results.
- No `android.permission.INTERNET` in the merged manifest or the APK. The main manifest declares it with
  `tools:node="remove"` so that it is stripped even if a library tries to add it, and CI fails the build if
  it ever appears.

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
| Text-to-speech | Android native `TextToSpeech` with an explicitly selected **offline English voice** (`Voice.isNetworkConnectionRequired == false`) | On-device TTS engine voice |
| Voice commands | Android native `SpeechRecognizer`; `createOnDeviceSpeechRecognizer()` on Android 12+ and `EXTRA_PREFER_OFFLINE` on Android 7–11 | On-device recognizer; the app has no INTERNET permission even on older versions |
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
- TTS completion is guarded by a matching **utterance id** plus a 20-second safety timeout, so the state
  machine can never stay locked in `SPEAKING` if an engine misbehaves.
- Speech recognition restarts automatically after `ERROR_NO_MATCH` / `ERROR_SPEECH_TIMEOUT`. Missing
  offline language packs, network-required recognizers, `ERROR_NETWORK`, `ERROR_SERVER`, etc. switch to the
  setup-instructions state instead of looping. `ERROR_NO_MATCH` is not treated as a failure.
- Microphone permission denial is non-fatal: the banner notice explains the loss and everything remains
  usable by tap/buttons.

### Permissions

The **complete** permission set of the merged manifest and the built APK (verified by CI):

| Permission | Type | Purpose / origin |
|---|---|---|
| `android.permission.CAMERA` | Dangerous (runtime) | Read the medicine box with the camera. Requested on first launch with a TalkBack-accessible rationale screen. |
| `android.permission.RECORD_AUDIO` | Dangerous (runtime) | Hands-free offline voice commands. Requested together with camera; denial falls back to tap/button control. |
| `android.permission.VIBRATE` | Normal | "Scanning" feedback and the urgent expired warning pattern. |
| `android.permission.ACCESS_NETWORK_STATE` | Normal (install-time, no prompt) | Contributed transitively by the bundled ML Kit libraries. It only lets library code query connectivity state; with **no `INTERNET` permission** the app cannot open any network connection. Kept so ML Kit's internal code does not fail when it checks connectivity. |
| `com.medread.ai.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | App-signature self-permission | Added automatically by AndroidX Core 1.13 for non-exported runtime broadcast receivers. Only the app itself can hold it. |

`android.permission.INTERNET` is **not** part of the app's permissions. `app/src/main/AndroidManifest.xml`
declares it with `tools:node="remove"` so the manifest merger strips it even if a library manifest
declares it. CI fails if `INTERNET` appears in any merged manifest or in the built APK, and also fails if
any permission outside the reviewed set above appears. No permission in the app's manifest grants network
access, and no networking library or API is used.

---

## Voice Commands

Voice listening runs continuously while the app is in the foreground and microphone permission is granted.
Matching is on the **whole utterance** (top hypothesis only) so an unrelated sentence containing a command
word cannot trigger an action. Optional "please" / "hey medread" style prefixes are tolerated.

| Spoken command | Accepted examples | Action |
|---|---|---|
| Scan | "Scan", "Read", "Scan please", "Read the medicine", "Start scan", "Start scanning" | Same as tapping the preview or the Scan button. Ignored while scanning or speaking. |
| Repeat | "Repeat", "Repeat please", "Say again", "Read again" | Replays the last result. Ignored while scanning. |
| Torch on | "Torch on", "Turn on torch", "Turn the torch on", "Light on", "Flashlight on" | Turns the back camera torch on. |
| Torch off | "Torch off", "Turn off torch", "Turn the torch off", "Light off", "Flashlight off" | Turns the back camera torch off. |
| Stop | "Stop", "Stop please", "Cancel", "Stop scanning", "Be quiet" | Cancels a scan or silences speech immediately; always returns to `IDLE`. |

Touch alternatives: tap anywhere on the camera preview to scan / cancel / silence; **Scan**, **Repeat** and
**Torch** buttons at the bottom; **Retry voice** and **Open settings** buttons on the offline-voice notice.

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

# 3) Bundled offline OCR is inside the APK
unzip -l app/build/outputs/apk/debug/app-debug.apk | grep -E 'libmlkit_google_ocr_pipeline|mlkit-google-ocr-models'

# 4) Install on a connected device
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### CI (GitHub Actions)

[`.github/workflows/build-apk.yml`](.github/workflows/build-apk.yml) runs on every push to `main` and on
pull requests:

1. JDK 17 + Gradle setup, `./gradlew test` (unit tests; 78 tests across 6 classes, run for both debug and
   release unit-test tasks).
2. `./gradlew assembleDebug`.
3. Fails if `android.permission.INTERNET` appears in **any merged manifest**, or if any permission outside
   the reviewed set (CAMERA, RECORD_AUDIO, VIBRATE, ACCESS_NETWORK_STATE, the app's dynamic-receiver
   self-permission) is present.
4. Fails if app source contains network API usage, or if `aapt2 dump permissions` on the built APK lists
   `android.permission.INTERNET` or any permission outside the reviewed set.
5. Verifies the bundled ML Kit OCR native library (`lib/*/libmlkit_google_ocr_pipeline.so`) and model
   assets (`assets/mlkit-google-ocr-models/...`) are packaged inside the APK.
6. Uploads the APK as the `MedRead-AI-debug-apk` workflow artifact (plus unit test reports).
7. Runs a separate **`emulator-smoke`** job that boots an Android 14 (API 34, `x86_64`) emulator, installs the
   built debug APK, and exercises three phases: cold first launch (permission screen), main screen with
   camera + microphone permissions granted, and tapping the preview centre to start a scan. Each phase must
   leave the app process alive, keep `MainActivity` as the resumed activity, and produce **no**
   `FATAL EXCEPTION` in logcat or the crash buffer (and no ANR). Logcats, crash buffers, activity dumps and
   screenshots are uploaded as the `MedRead-AI-emulator-diagnostics` artifact even when the job fails.

The expected debug APK is about 50 MB because the offline OCR model and native pipeline are bundled inside it.

Download it from **Actions -> Build APK -> latest run -> Artifacts**.

### Offline test steps on an Android phone

These steps are the intended acceptance test. See [Limitations](#limitations) for what has and has not
been exercised on physical hardware in this repository's history.

1. Download `MedRead-AI-debug-apk` from the latest green **Build APK** workflow run.
2. Install `app-debug.apk` on the phone (allow "Install unknown apps" for your file manager or use
   `adb install -r app-debug.apk`).
3. **Before first launch**, turn on **Airplane Mode** and turn **Wi-Fi off**. Keep it off for the whole
   test. (The app cannot use the network even if you leave it on, because it has no INTERNET permission.)
4. Open **MedRead AI**. Confirm the permission screen explains Camera / Microphone / Offline using
   TalkBack or large text.
5. Tap **Continue** and grant **Camera** and **Microphone** (or deny Microphone to test the graceful
   fallback: the notice should offer **Allow microphone** / **Open app settings** and the scan buttons and
   screen taps must still work).
6. If TalkBack prompts about offline speech: enable the device's offline English TTS voice under
   **Settings -> System -> Languages & input -> Text to speech output** and offline English recognition
   under **Settings -> System -> Languages & input -> Voice input / On-device recognition** (or Google ->
   Settings -> Voice -> Offline speech recognition). Return to the app and tap **Retry voice**.
7. With Airplane Mode on, say **"Scan"**. Expected: brief vibration, banner shows *Scanning* and TTS says
   *"Scanning"*.
8. Point the camera steadily at a clearly printed medicine box with a visible `EXP` / `Expiry` / `Use Before`
   date. Hold still for about a second so two sharp frames can be captured.
9. Expected spoken output:
   - readable + future date: *"Possible medicine name: [Name]. Expiry date: [Date]."* then
     *"The printed expiry date has not passed. Please confirm with a pharmacist."*
   - readable + past date: urgent vibration + *"Warning! This medicine is expired. Do not use it."*
   - blurry, missing, or contradictory dates: *"I cannot read this safely. Turn the box or ask someone."*
10. Say **"Repeat"** – the last result is spoken again. Say **"Stop"** while it speaks – speech and any
    vibration stop immediately and the banner shows *Stopped*.
11. Tap anywhere on the camera preview – a scan starts immediately. Tap again while scanning – the scan is
    cancelled. Tap while a result is speaking – speech stops immediately.
12. Say **"Torch on"** / **"Torch off"**, and test the **Torch** button. If the phone has no flash the app
    says the torch is unavailable.
13. Confirm in Android **Settings -> Apps -> MedRead AI -> Permissions** that only Camera and Microphone (and
    no Internet-related entries) are requested, and that no photos appear in any gallery or app storage.

### Offline guarantee verification (automated)

The workflow asserts all of the following on every push:

- `grep 'android.permission.INTERNET'` finds nothing in every merged manifest under
  `app/build/intermediates/**/merged*/**/AndroidManifest.xml`; the permission list is also checked against
  the reviewed set above.
- `aapt2 dump permissions app-debug.apk` output does not contain `android.permission.INTERNET` and only
  lists permissions from the reviewed set (`CAMERA`, `RECORD_AUDIO`, `VIBRATE`, `ACCESS_NETWORK_STATE`,
  and `com.medread.ai.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`). Note that `ACCESS_NETWORK_STATE` is a
  library-contributed install-time permission and does **not** allow network access on its own; only
  `INTERNET` does, and it is absent.
- `app-debug.apk` contains `lib/*/libmlkit_google_ocr_pipeline.so` and
  `assets/mlkit-google-ocr-models/...` so OCR works without any runtime model download.
- The app's source tree contains no HTTP client / network API usage (`INTERNET` is never requested).

---

## Limitations

Be aware of these real-world constraints; the app is designed to fail **safe**, not to guess.

- **No physical-phone validation has been performed in this repository's build environment.** The pure
  Kotlin core is covered by 78 JVM unit tests, and the Android build + offline manifests are verified in
  GitHub Actions. The `emulator-smoke` job runs the built APK on a headless Android 14 (`x86_64`) emulator
  to catch startup and scan-path crashes (first launch, camera screen, preview tap), but an emulator cannot
  validate real camera autofocus/exposure, OCR accuracy on printed medicine boxes, TTS audio, offline
  `SpeechRecognizer` behaviour with a real voice pack, torch hardware, vibration feel or TalkBack speech.
  Treat the first install on a physical phone as acceptance testing (see the checklist above).
- **Bundled model size**: bundling the ML Kit Latin OCR model and native pipeline increases APK size
  compared with unbundled, network-downloaded recognition. This is the deliberate cost of offline
  operation.
- **English only**: OCR is the Latin script model, and speech output / commands target English (`en-US`).
- **Printed text only**: the parser works on OCR text lines from visible packaging. Very small, curved,
  embossed, faded, dot-matrix or reflective dates may not be readable; the app reports that it cannot read
  safely rather than guessing.
- **Expiry formats**: supported formats are `MM/YYYY`, `MM/YY`, `MMM YYYY` and `DD/MM/YYYY` associated with
  an expiry anchor. Other formats, bare numbers, or dates split across distant lines may be rejected.
- **Month-only dates** are treated as valid through the last day of that month.
- **Medicine name heuristic**: the name is chosen by layout/pattern heuristics from OCR lines. It is spoken
  as *"Possible medicine name"* precisely because it can be wrong on unusually formatted packages.
- **Offline voice availability depends on the phone**: Android does not allow an app to install a TTS voice
  or offline speech-recognition language pack silently. On devices without an offline English voice or
  on-device recognizer, voice commands/TTS cannot work until the user installs one in Settings; the app
  shows and speaks setup instructions and remains usable by touch.
- **Old Android versions (7–11)**: `SpeechRecognizer` only receives `EXTRA_PREFER_OFFLINE`; a recognizer
  that ignores it cannot reach the network anyway because the app lacks `INTERNET` permission, so it may
  simply be unavailable. Those devices show the setup notice.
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
| `junit:junit` | 4.13.2 | Eclipse Public License 1.0 | Pure JVM unit tests |

No networking library (OkHttp, Retrofit, Ktor, Volley, etc.) is included. No analytics, crash-reporting or
advertising SDKs are included. Android's built-in `TextToSpeech`, `SpeechRecognizer`, `Vibrator`/
`VibratorManager` and Compose APIs are used directly with no extra dependency.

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
        │   ├── java/com/medread/ai/
        │   │   ├── MainActivity.kt
        │   │   ├── MedReadViewModel.kt    # state machine owner, OCR pipeline, scan session lifecycle
        │   │   ├── SpeechController.kt    # offline TTS voice selection, completing/transient speech
        │   │   ├── VoiceCommandController.kt # offline SpeechRecognizer loop
        │   │   ├── ui/MedReadApp.kt       # permission gate, banner, notice cards, Scan/Repeat/Torch buttons
        │   │   ├── ui/CameraPreview.kt    # CameraX Preview + ImageAnalysis, TorchController bridge
        │   │   ├── ui/Theme.kt            # black / yellow / white high-contrast Material 3 theme
        │   │   └── core/                  # pure Kotlin, Android-free, unit-tested
        │   │       ├── MedicineParser.kt
        │   │       ├── ScanAccumulator.kt
        │   │       ├── ScanStateMachine.kt
        │   │       ├── VoiceCommandParser.kt
        │   │       ├── ResultMessages.kt
        │   │       ├── FrameQuality.kt
        │   │       └── VoiceSetupMessages.kt
        │   └── res/                       # strings, theme, custom MedRead AI launcher/badge logo vectors
        └── test/java/com/medread/ai/core/ # 78 JUnit tests
```

---

## Unit Tests

The safety-critical logic lives in the pure Kotlin `core` package and is covered by JUnit tests:

| Test class | Focus |
|---|---|
| `MedicineParserTest` | Expiry anchors, formats (`MM/YYYY`, `MM/YY`, `MMM YYYY`, `DD/MM/YYYY`), month-end validity, ignoring MFG/LOT/MRP, conflicts, missing expiry/name, medicine-name heuristics |
| `ScanAccumulatorTest` | Two consecutive sharp frames required, blur/low-confidence rejection resets streak, agreement/conflict across frames, missing expiry/name after two frames, timeout decision |
| `ScanStateMachineTest` | `IDLE -> SCANNING -> SPEAKING -> IDLE`, anti-spam, Stop from every state, tap semantics, Repeat rules |
| `VoiceCommandParserTest` | Whole-utterance Scan/Read/Repeat/Torch on/Torch off/Stop matching, rejected partial sentences |
| `ResultMessagesTest` | Exact spoken strings, expired vs not-expired wording, unsafe message, never saying "safe" |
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
