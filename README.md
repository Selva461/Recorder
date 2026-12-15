# Power Recorder (Android)

A quick-capture voice recorder with an optional call recorder.

## Features
- **Quick-record trigger**: press volume or power 3× in any app to start/stop (vibration feedback). Optional **shake twice**.
- **Library**: search, sort (newest/oldest/longest/largest/name), filter tabs (All, Voice, Calls, Starred, your folders), rename, star, folders, call recordings marked with the caller's number.
- **Multi-select**: share, delete, star, move, or export many at once.
- **Player**: waveform with tap/drag seek, speed 0.5×–2×, ±10 s, keeps playing in the background with media controls (notification, lock screen, headset).
- **Transcription**: on-device speech-to-text (Android 13+, offline once the language pack is installed). Copy or share the text.
- **Backup**: export selected or all recordings (with transcripts) as a zip; share it or save to Downloads.
- **App lock** with your phone's fingerprint/face/PIN. **Light/dark/system theme**. First-run tutorial.
- **Pause / resume** and **bookmarks** while recording (in the app and the notification); bookmarks show on the waveform.
- **Notes** on recordings (searchable), **trim** a recording into a new copy (lossless), **auto-delete** old recordings (starred kept).
- **"Recording saved" notification** with Share / Open, **home-screen widget** with a live timer, **storage guard**.
- Call recording is turned off for now (`Features.CALL_RECORDING`); its code is kept.

## Build
Push to GitHub; the workflow builds a signed release APK (Actions → artifacts, and a GitHub Release).
Requires Android 8.0+.

## Battery
Idle listening is event-driven (no polling). Shake detection uses the accelerometer only while enabled.
Recording holds a wake lock with a safety timeout so it can never leak.
