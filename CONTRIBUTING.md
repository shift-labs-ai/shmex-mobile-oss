# Contributing to Shmex Mobile

Thanks for helping. Bug reports, ideas and pull requests are all welcome.

## Reporting a bug

Open an issue with:

- your phone model and Android version,
- the app you were dictating into,
- what you expected and what happened,
- the relevant lines of `adb logcat -s ShmexMobile` if available. Review and redact them first.
  Never attach keys, private text, recordings or unredacted screenshots.

## Making a change

1. Fork the repository and create a branch from `main`.
2. Run `./gradlew testDebugUnitTest assembleDebug lintDebug` and try the change on a real phone or an emulator
   (Android 13 or later). The emulator's microphone is silent unless you feed it audio.
3. Keep pull requests focused: one change, with a short description of what it does and
   how you tested it.
4. The build check on GitHub must pass.

Please keep the privacy promises in the README true. A change that reads more of the screen,
sends data somewhere new or stores anything must say so in the README in the same pull request.

By contributing you agree that your contribution is licensed under the MIT licence.

## Manual checks for changes to recording or insertion

Use synthetic speech and disposable text fields. Live transcription uses your own paid key.

- With no key, tapping the bubble should prompt for setup before recording.
- Finish a short sentence in a normal field. Confirm the words appear once, at the cursor.
- Cancel a recording and try silence. Neither should insert text or trigger transcription.
- Switch to another field in the same app before the answer arrives. The second field must stay unchanged.
- Check that a password field has no idle bubble. Check the hint switch is off on a fresh install.
- Remove the key and reopen the app. It should ask for a key again.
