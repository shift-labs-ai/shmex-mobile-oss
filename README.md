# Shmex Mobile

Voice dictation for Android that types into any app. Tap a text field and a small bubble
appears beside the keyboard; tap it, speak, tap again, and your words are typed at the
cursor. Transcription is done by OpenAI with your own API key.

Shmex Mobile is the Android companion to Shmex, Shift Labs' dictation app for the Mac.

- Works in any app with a normal text field: messaging, email, notes, browsers.
- Any language OpenAI's speech models recognise. It works the language out from your
  voice, or you can tell it which one to expect (Hebrew and English are built in as choices).
- No keyboard to switch to: it sits beside the keyboard you already use.

Kotlin and Jetpack Compose, Android 13 and later. There are no prebuilt downloads: build it
yourself (below) and install it on your phone.

## What it reads and where your voice goes

Shmex Mobile is an accessibility service, which is a powerful permission. Here is exactly
what it does with it.

- **Your voice.** Recording starts only when you tap the bubble and stops when you tap again
  (or after 5 minutes). The recording is sent to OpenAI's transcription service
  (`api.openai.com`) under your API key, and to nowhere else. It is not saved on the phone.
  OpenAI's handling of API data is described in its own policies.
- **Text fields.** Android tells the app when a text field starts and stops taking input,
  the same signal a keyboard gets. That is how it knows when to show the bubble.
- **Text it reads.** Only in the field you are dictating into, and only during a dictation:
  - up to 300 characters before the cursor, sent to OpenAI with the recording as a hint for
    names and spelling. You can switch this off under Options. It is never read in fields
    that ask not to be learned from (private or incognito fields);
  - the field's text just after typing, to check the words actually arrived. If they did
    not, it pastes them into that field instead, or copies them to the clipboard and tells you.
- **Where it never shows.** Password, number, phone and date fields, the lock screen and the
  phone dialer.
- **Logs.** The app logs lengths, timings and outcomes to the phone's system log, never your
  words.
- **Your API key** is stored on the phone, encrypted with a key held in the Android
  Keystore. It is excluded from backups and device transfer, and sent only to OpenAI.

There is no analytics, no account and no server of ours in the path.

## Build and install

You need Android Studio (for the Android SDK and its bundled JDK), a phone with Android 13 or
later, and an [OpenAI API key](https://platform.openai.com/api-keys).

```bash
git clone https://github.com/shift-labs-ai/shmex-mobile-oss.git
cd shmex-mobile-oss
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Open the project in Android Studio and press Run if you prefer. On macOS without Android
Studio on your `PATH`, set `ANDROID_HOME` (usually `~/Library/Android/sdk`) and `JAVA_HOME`
(Android Studio's `Contents/jbr/Contents/Home`) first.

## Set up on the phone

1. Open Shmex Mobile and allow the microphone.
2. Tap **Open** to go to Accessibility settings, choose **Shmex Mobile** and switch it on.
3. Tap **Add key** and paste your OpenAI API key.
4. Tap any text field. The bubble appears beside the keyboard.

Drag the bubble to move it; it snaps to the nearer edge and remembers its height.

To give the phone its key without typing it, a debug build reads a one-time file from its
private folder, stores the key encrypted and deletes the file:

```bash
echo '{"openAiKey":"sk-..."}' | adb shell "run-as ai.shiftlabs.shmex.mobile sh -c 'cat > files/setup.json'"
```

## How it works

| Piece | What it does |
| --- | --- |
| `service/DictationAccessibilityService` | Shows the bubble when a field is ready, runs the dictation, and types the result through the keyboard-style connection Android gives accessibility services (API 33). Checks the text arrived, and pastes or copies it when it did not. |
| `overlay/BubbleView` | The bubble: idle, listening (cancel, live waveform, finish), working, done, and a short message when something fails. |
| `audio/Recorder` | 16 kHz mono recording with a loudness level for the waveform. |
| `service/RecordingService` | Runs only while recording, so the phone shows that the microphone is in use. |
| `transcription/Engines` | The OpenAI call: `gpt-4o-transcribe`, falling back to `whisper-1` when that model is not offered to your key. |
| `core/Settings` | Settings, with the API key encrypted by the Android Keystore. |
| `ui/MainActivity` | The one screen: setup steps, key, language and options, and a box to try it in. |

## Troubleshooting

- **The bubble does not appear.** Check that Shmex Mobile is still switched on under
  Accessibility. Android switches an app's accessibility service off when the app is
  force-stopped; `adb install -r` keeps it on. If you assigned the accessibility shortcut
  button to Shmex Mobile, one tap on it switches the service off. The app posts a
  notification when that happens.
- **"Copied. Long-press the box and paste".** The app the field belongs to did not accept
  typed text. The words are on the clipboard.
- **Watching it work:** `adb logcat -s ShmexMobile`

## Contributing

Issues and pull requests are welcome. See [CONTRIBUTING.md](CONTRIBUTING.md). To report a
security problem, see [SECURITY.md](SECURITY.md).

## Licence

MIT. See [LICENSE](LICENSE).
