# MedRead AI - Refined Build Prompt / Specification

> This is the refined, implementation-ready version of the MedRead AI prompt. It resolves ambiguities in the
> original brief (offline speech fallback, OCR confidence, permission handling, multi-frame rules) and is the
> specification the code in this repository was built against.

## Role

You are a senior Android engineer building an accessibility-first, **100% offline** native Android app
called **MedRead AI** for blind and low-vision users. Build the complete, working project in the workspace
root, commit it, push it to `https://github.com/laiba73/MedRead-AI` (public repo, branch `main`), and prove
via CI that tests pass, the debug APK builds, and the app has no INTERNET permission.

## Product Goal

A user points an Android phone at a medicine box and taps or says "Scan". The app reads the printed
medicine name and printed expiry date **entirely on the device**, speaks the result in clear English, and
warns urgently if the printed expiry date has passed. If it cannot read the text confidently and
consistently, it must say so plainly and never guess.

MedRead AI is a reading aid, **not** a medical device or pharmacist. It must never give dosage instructions
or medical advice, and must never describe any medicine as "safe", "good to take", "fine", or similar. It
may only say the printed expiry date has or has not passed and ask the user to confirm with a pharmacist.

## Hard Constraints (non-negotiable)

1. **Offline NFR**: after install, everything works in Airplane Mode. No servers, no cloud APIs, no
   analytics, no accounts, no runtime model downloads.
2. **No network permissions**: do not request `android.permission.INTERNET` or
   `android.permission.ACCESS_NETWORK_STATE`. Declare both with
   `tools:node="remove"` in the main manifest so manifest merging strips them even if a library adds them.
   Verify their absence in both the **merged manifest** and the **built APK** (`aapt2 dump permissions`).
3. **No photo storage**: never write camera frames or images to disk or media storage. Use CameraX
   `Preview` + `ImageAnalysis` only; no `ImageCapture`; close every `ImageProxy`.
4. **No fake data**: no hardcoded demo medicines, no sample results, no login.
5. **No secrets**: no API keys, tokens or keystores in the repository.
6. **Accessibility**: large high-contrast text (black + bright yellow/white), full TalkBack labels and live
   regions, vibration, spoken prompts and spoken results, large touch targets, hands-free voice commands.

## Tech Stack

- Kotlin 1.9.24+ (use Kotlin 2.0.21 with the `kotlin.plugin.compose` plugin), Jetpack Compose Material 3,
  CameraX, AndroidX Activity/Lifecycle.
- minSdk 24, compileSdk 34, targetSdk 34, JDK 17.
- Gradle wrapper (Gradle 8.9) committed; `gradle.properties` contains `org.gradle.jvmargs=-Xmx2048m`.
- Android project root = repository root (`settings.gradle.kts`, `app/` module, package `com.medread.ai`).
- OCR: bundled ML Kit Latin text recognition `com.google.mlkit:text-recognition:16.0.0` (model assets and
  native pipeline inside the APK; no Play Services dynamic download).
- TTS: Android native `TextToSpeech` with an installed offline English voice.
- Voice commands: Android native `SpeechRecognizer` using `createOnDeviceSpeechRecognizer()` on API 31+ and
  `createSpeechRecognizer()` + `EXTRA_PREFER_OFFLINE` on API 24-30.

## Runtime Permissions and First Launch

- Request `CAMERA` and `RECORD_AUDIO` on first launch behind a TalkBack-accessible explanation screen
  (Camera, Microphone, Offline points). `VIBRATE` is a normal permission used for the mandated vibration.
- If `RECORD_AUDIO` is denied, do not block the app: show a persistent notice with **Allow microphone** and
  **Open app settings** actions and keep tap/button control fully usable.
- If `CAMERA` is denied, keep the permission screen with retry and **Open app settings**; explain that
  Android may stop showing the prompt after repeated denial.
- Re-check permissions on `ON_RESUME` so returning from Settings updates state.

## Hands-Free Triggers

1. **Voice**: start a continuous offline recognition loop when the app is in the foreground and the
   microphone permission is granted. Accept whole-utterance commands (top hypothesis only, with optional
   "please" / wake prefixes):
   - `"Scan"` / `"Read"` (plus natural variants such as "start scan", "read the medicine") -> start scan.
   - `"Repeat"` ("say again", "read again") -> replay last result.
   - `"Torch on"` / `"Torch off"` (natural variants) -> toggle torch.
   - `"Stop"` (plus "cancel", "stop scanning") -> cancel scan or stop speech immediately.
   - Restart listening after `ERROR_NO_MATCH` / `ERROR_SPEECH_TIMEOUT`; recreate on busy/client errors;
     on network-required / missing-language errors switch to setup instructions instead of looping.
2. **Touch**: tapping anywhere on the full-screen camera preview starts a scan from `IDLE`; during
   `SCANNING` it cancels the scan; during `SPEAKING` it interrupts TTS immediately.
3. On-screen buttons: large **Scan**, **Repeat**, **Torch** buttons with complete TalkBack
   `contentDescription`s; Scan is disabled unless `IDLE`, Repeat is disabled while `SCANNING`, Torch is
   enabled when the camera is ready and its description reflects the current state.

## Offline Voice Setup Guidance

Android does not let apps silently install TTS voices or offline speech packs. If no offline English TTS
voice is installed (`Voice.isNetworkConnectionRequired == false`) or on-device recognition is unavailable:

- Show a persistent, TalkBack-readable on-screen notice with step-by-step instructions to enable offline
  English TTS ("Text to speech output") and offline English speech recognition ("Voice input" /
  "On-device recognition" / Google "Offline speech recognition"), plus **Retry voice** and
  **Open settings** buttons.
- Speak the instructions once when the condition is detected and the app is idle.
- Still attempt speech through the fallback language where possible; never lock the state machine — a
  failed or timed-out utterance must still return the app to `IDLE`.
- Re-check voice availability when returning to the foreground and on **Retry voice**.

## State Machine

`IDLE -> SCANNING -> SPEAKING -> IDLE`

- Trigger (voice Scan/Read, Scan button, tap in IDLE) -> `SCANNING`: vibrate briefly, banner shows
  scanning status, speak `"Scanning"`.
- Scan triggers are ignored while `SCANNING` or `SPEAKING` (anti-spam lock).
- Only a result from `SCANNING` moves to `SPEAKING`. `Repeat` from `IDLE`/`SPEAKING` moves to `SPEAKING`;
  `Repeat` during `SCANNING` is ignored.
- `stop()` / tap during `SCANNING` or `SPEAKING` -> `IDLE` immediately; TTS is interrupted immediately.
- `onSpeechFinished()` only transitions `SPEAKING -> IDLE`. Guard completion with the matching utterance id
  and a safety timeout (~20 s). Never leave the app stuck in `SCANNING` (10 s scan timeout -> unsafe
  message) or `SPEAKING`.
- While `SPEAKING`, a tap or `"Stop"` interrupts ongoing TTS immediately.

## Capture and Multi-Frame Stability

- Only analyse frames while `SCANNING`; otherwise close them immediately.
- Reject frames that are too dark/too bright (mean luma outside 25..240) or blurry (Laplacian variance
  below 40). A rejected frame resets the consecutive-frame streak.
- Allow only one OCR request in flight at a time; use `STRATEGY_KEEP_ONLY_LATEST` and a single analysis
  thread; latch the current scan session id so stale OCR callbacks from cancelled/timed-out scans are
  discarded.
- Aggregate ML Kit line confidences: average finite values > 0 (capped at 1). If ML Kit reports no usable
  confidence (all 0 / unavailable), pass `null` and rely on the sharpness gate, parser and two-frame rule.
  A reported average below 0.55 rejects the frame and resets the streak.
- Accept OCR only when **2 consecutive sharp, confident frames** agree on the expiry validity date.
- Conflict (two different expiry dates within a frame or across frames), missing expiry after two
  consecutive good frames, or missing credible medicine name after two consecutive good frames -> unsafe,
  never guess.

## Expiry and Name Parsing Rules (pure Kotlin, unit-tested)

- Extract expiry **only** from lines clearly associated with anchors: `EXP`, `EXP.`, `EXP DATE`,
  `EXP. DATE`, `EXPIRY`, `EXPIRY DATE`, `USE BEFORE`, `USE BY`, `BEST BEFORE`, `VALID UNTIL`, `VALID TILL`
  (case-insensitive, tolerant of OCR noise around separators).
- Supported date formats: `MM/YYYY`, `MM/YY`, `MMM YYYY` (e.g. `Jan 2027`, `Sept 2026`), `DD/MM/YYYY`.
- A month-only date is valid until the **last day of that month** (e.g. `02/2027` / `Feb 2027` ->
  `2027-02-28`; leap years respected).
- Ignore manufacturing and non-expiry fields: `MFG`, `MFD`, `Manufactured`, `Mfg. Date`, `LOT`, `Batch`,
  `B.No`, `MRP`, `Rs`, `Price`, `P.T.O.` and similar numbers. Never treat them as expiry.
- Reject implausible months/dates (month 1-12, valid day for the month).
- Medicine name: first credible product-name line — mostly letters, not a label/anchor/date/number/price,
  not a manufacturer/marketing/instruction phrase (`MADE IN`, `PRODUCT OF`, `DISTRIBUTED BY`, `STORE IN`,
  `PROTECT FROM`, `DO NOT`, `SHAKE WELL`, `READ THE`, `SEE LEAFLET`, `FOR USE ONLY`, `RX`, `OTC`, etc.).
- Return typed results: `Ok(name, expiry)`, `MissingExpiry`, `MissingName`, `Conflict`.

## Spoken Output (exact wording)

| Situation | Output |
|---|---|
| Clear detection | `"Possible medicine name: [Name]. Expiry date: [Date]."` followed by the status sentence below |
| Printed expiry date has passed (valid-until date < today) | Urgent vibration + `"Warning! This medicine is expired. Do not use it."` |
| Printed expiry date has not passed | `"The printed expiry date has not passed. Please confirm with a pharmacist."` |
| Blurry / missing / conflicting expiry or missing name / timeout | `"I cannot read this safely. Turn the box or ask someone."` |

- Speak the result **once** (`QUEUE_FLUSH`), then return to `IDLE` when TTS completes.
- Never use the words "safe", "good to take", or give any usage/dosage advice.
- Expired results also show an urgent banner (yellow background, black text) and use an assertive live
  region; normal banners are black with white/yellow text and a polite live region.

## UI Requirements

- Edge-to-edge full-screen camera preview (`PreviewView`, fill-center) as the background.
- Top high-contrast status banner (black + bright yellow border/white large text; expanded text for
  urgent/expired) with TalkBack live region; persistent notice cards for microphone denial and offline
  voice setup; tapping the preview underlays the controls.
- Bottom row of three large buttons: **Scan**, **Repeat**, **Torch** (min height 80 dp) with bold 21 sp+
  labels, bright yellow background, black text; disabled states still legible.
- All functional text >= 17-40 sp, high contrast, scrollable notice cards so long instructions never push
  controls off-screen.
- Permission gate screen: custom logo, app name, "Created by Laiba", one-line purpose, Camera / Microphone /
  Offline points, primary button, and Open app settings after a request.
- The high-contrast status banner on the main screen also carries the small logo mark next to the status text.

## Branding and Attribution

- Provide a **unique, original MedRead AI logo** (not a generic Android or stock medical-cross icon): a
  two-tone medicine capsule with black "reading lines" framed by four scan brackets, on a black badge with
  the app's yellow outline. Use it for the adaptive/legacy launcher icons, the permission screen, the
  status banner, and as `docs/logo.svg` + `docs/logo.png` for the README.
- The repository has exactly **one contributor: Laiba** (`@laiba73`). `LICENSE` reads
  `Copyright (c) 2026 Laiba`; README, in-app permission screen and LICENSE must not list additional people or
  "contributors" in the plural.

## Platform Requirements to Satisfy

- `MainActivity` calls `enableEdgeToEdge`, hosts Compose, notifies the ViewModel in `onStart`/`onStop` so
  voice listening runs only in the foreground and active work stops in the background.
- `CameraPreview` binds `Preview` + `ImageAnalysis` to `DEFAULT_BACK_CAMERA`; exposes a `TorchController`
  to the ViewModel using `camera.cameraControl.enableTorch`; reports unavailable torch/camera gracefully
  (camera failure shows a status message and speaks it when idle); unbinds on dispose.
- `AndroidManifest.xml`: permissions `CAMERA`, `RECORD_AUDIO`, `VIBRATE` (+ `INTERNET` and
  `ACCESS_NETWORK_STATE` with `tools:node="remove"`); `<queries>` for `android.speech.RecognitionService` and
  `android.intent.action.TTS_SERVICE`; `allowBackup="false"`, `usesCleartextTraffic="false"`; back camera
  required, flash and microphone optional.
- Compose Material 3 theme with black/yellow/white high-contrast color scheme.

## Testing and CI

- Isolate parsing, accumulation, state machine, voice command matching, messages and frame quality in a
  pure Kotlin `core` package with no Android imports.
- Write comprehensive JUnit 4 tests and make `./gradlew test` pass.
- Make `./gradlew assembleDebug` produce `app/build/outputs/apk/debug/app-debug.apk`.
- `.github/workflows/build-apk.yml` (JDK 17, Ubuntu, Gradle wrapper): run `./gradlew test`, run
  `./gradlew assembleDebug`, fail if `INTERNET` or `ACCESS_NETWORK_STATE` appears in any merged manifest,
  fail if either appears in `aapt2 dump permissions`, verify bundled OCR native lib + model assets exist in
  the APK, upload the APK artifact (`MedRead-AI-debug-apk`) and test reports. If a local Android SDK is
  unavailable, CI is the authoritative build; fix every failure and push until the workflow is green.
- Add an `emulator-smoke` CI job that installs the built debug APK on an API 34 x86_64 emulator and fails on
  any crash/ANR or loss of the resumed `MainActivity` across: cold first launch, main camera screen with
  permissions granted, and tapping the preview to start a scan. Upload diagnostics (logcat, crash buffer,
  screenshots) on every run.
- Include `.gitignore`, MIT `LICENSE` (sole copyright holder Laiba), and a detailed `README.md` covering
  Problem Statement, Offline Architecture, Voice Commands, APK Build & Offline Test Steps, Limitations,
  Libraries Used, AI Tools Used, the custom logo, and a single-contributor section naming Laiba.

## Safety and Privacy Checklist (must all be true)

- [ ] No `android.permission.INTERNET` or `android.permission.ACCESS_NETWORK_STATE` in merged manifest or APK.
- [ ] No networking APIs or SDKs in app code.
- [ ] No photo/file saving of camera frames; no `ImageCapture`.
- [ ] No dosage/medical advice; never says "safe" / "good to take".
- [ ] No demo data, accounts or analytics.
- [ ] Offline voice missing -> clear on-screen + spoken setup instructions; touch fallback works.
- [ ] Blurry/missing/conflicting -> `"I cannot read this safely. Turn the box or ask someone."`
- [ ] Expired -> urgent vibration + `"Warning! This medicine is expired. Do not use it."`
- [ ] Not expired -> `"The printed expiry date has not passed. Please confirm with a pharmacist."`
- [ ] State machine never locks in `SCANNING` or `SPEAKING`; `Stop` and taps interrupt immediately.
- [ ] Tests, debug APK build and the emulator launch/scan smoke test are green in CI; artifacts uploaded.
- [ ] Unique MedRead AI logo is used for launcher icons, permission screen, banner and README.
- [ ] Sole contributor is Laiba in README, LICENSE and the in-app credit; no plural "contributors".

## Final Report (state only verified facts)

1. Unit test results (count and pass/fail from CI logs).
2. APK build status and exact path / CI run link and artifact.
3. Confirmation that `android.permission.INTERNET` is absent from merged manifest and built APK (with
   evidence from CI checks).
4. Anything not tested on a physical Android phone.
5. Live GitHub repository URL.
