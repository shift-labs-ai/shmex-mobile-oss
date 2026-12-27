# Shmex Mobile

[![Android build and tests](https://github.com/shift-labs-ai/shmex-mobile-oss/actions/workflows/build.yml/badge.svg)](https://github.com/shift-labs-ai/shmex-mobile-oss/actions/workflows/build.yml)

Dictate into Android text fields without switching keyboards. Tap the microphone bubble,
speak, then tap the check mark. Shmex Mobile inserts the transcript at the cursor.
Drag the bubble to move it. Tap × while recording to discard the audio.

**Android 13 or later · Build from source · Bring your own OpenAI API key**

OpenAI transcribes your recordings over the internet and charges your API account.
There is no Shift Labs account, relay server or analytics service. This is not offline dictation.

<p align="center">
  <img src="docs/speaking.png" width="32%" alt="Recording controls above the keyboard: cancel, waveform and finish">
  <img src="docs/ready.png" width="32%" alt="Sample text at the cursor and the microphone bubble beside the keyboard">
</p>

## Build and install

1. Clone this repository and open the project in Android Studio.
2. Install Android SDK Platform 35 and platform tools in SDK Manager. Use JDK 21 for Gradle.
3. Connect an Android 13+ phone with USB debugging enabled, select it and press **Run**.

Or, on macOS or Linux with `JAVA_HOME` and `ANDROID_HOME` set and `adb` on your path:

```sh
git clone https://github.com/shift-labs-ai/shmex-mobile-oss.git
cd shmex-mobile-oss
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

We do not distribute binaries. The debug build is for your own testing. Only install code you
trust, use a dedicated key with limited permissions, and keep debugging access restricted.

## First dictation

1. Open Shmex Mobile. Under **Where your voice goes**, tap **Add key** and enter an
   [OpenAI API key](https://platform.openai.com/api-keys) with transcription access.
   Check [API pricing](https://openai.com/api/pricing/) before use.
2. Allow the microphone. Tap **Open** and enable **Shmex Mobile** in Accessibility.
   Read the permission notes below before enabling it.
3. Tap **Try it here** to open the keyboard. Tap the bubble, speak, then tap ✓.
   Review the text before sending it. The app does not press Send.

Language detection is automatic. You can also select English, Hebrew or both.
To stop using the app, disable its accessibility service and tap **Remove key**.
Removing a key from this phone does not revoke it at OpenAI.

## Privacy and permissions

- **Microphone.** Audio is buffered in memory for up to five minutes. Finishing a recording
  (including reaching the time limit) sends eligible audio directly to `api.openai.com` over
  HTTPS. Cancelled, very short and silent recordings are discarded locally. The app does
  not write an audio or transcript history. [OpenAI's data controls](https://platform.openai.com/docs/guides/your-data)
  govern data it receives.
- **Accessibility.** This permission can expose window contents. The app checks keyboard
  position and the active editor. It reads text around the cursor for spacing and may read
  the full focused field before and after insertion to verify delivery. These checks run
  locally. It does not track later edits. It skips fields reported as passwords, numbers,
  dates and phone numbers. Apps can mislabel fields; avoid dictating sensitive information.
- **Spelling hints are off by default.** If you enable **Use nearby text as a hint**, up to
  300 characters before the cursor can accompany your audio. Fields requesting no personalised
  learning skip this hint. This does not prevent sending the audio itself.
- **Clipboard.** If typing fails, the app can paste through the Android clipboard. If the
  original input session changes, it copies the result for manual pasting instead of typing
  into the new field. This replaces existing clipboard contents. The copy is marked sensitive;
  that hides previews on supported systems, not access by other software such as keyboards.
- **Key and logs.** The saved key is encrypted using Android Keystore and excluded from backup.
  It authenticates requests to OpenAI. The app stores settings and last-run status locally.
  Diagnostic logs include timing, lengths, audio levels and outcomes, not keys or transcripts.

## Troubleshooting

| Symptom | What to check |
| --- | --- |
| No bubble | Open the on-screen keyboard in a normal text field. Check Accessibility again after force-stopping the app. |
| OpenAI rejects a request | Check the key, model access, API billing and network connection. A ChatGPT subscription does not cover API usage. |
| Text is copied instead of inserted | Return to the intended field and paste manually. Some editors do not support direct insertion. |
| Transcription takes time | Upload starts when recording finishes. The app tries `gpt-transcribe`, with `gpt-4o-transcribe` as a fallback for model access or language errors. A suspected echo of a spelling hint can trigger another request without the hint. Retries may cost extra. |

## Development

The [accessibility service](app/src/main/java/ai/shiftlabs/shmex/service/DictationAccessibilityService.kt)
coordinates recording and delivery. The [OpenAI client](app/src/main/java/ai/shiftlabs/shmex/transcription/Engines.kt)
is the only network path. Run `./gradlew testDebugUnitTest assembleDebug lintDebug` without a key.

[Contributing](CONTRIBUTING.md) · [Private security reports](SECURITY.md) · [MIT license](LICENSE)
