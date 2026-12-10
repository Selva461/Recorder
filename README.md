# Power Recorder (Android)

Press the power button 3 times quickly to start recording audio. Press it 3 more times to stop.

## Build
- **Android Studio:** open this folder and click Run.
- **GitHub:** push this folder to a repo. The included workflow builds `app-debug.apk`, which you can download from the run's Artifacts.

## Use
1. Open the app, allow microphone + notifications, tap **Enable**.
2. Press the power button 3× within 3 seconds to start recording (1 long vibration).
3. Press it 3× again to stop (2 short vibrations). Recordings auto-stop after 1 hour.
4. Recordings appear in the app (tap to play, long-press to delete).
   They are stored in `Android/data/com.example.powerrecorder/files/recordings/`.

## Notes
- Set the app's battery usage to **Unrestricted** so Android doesn't kill the listener.
- After a phone restart, open the app and tap Enable again. Android 14+ doesn't let a microphone service start on its own at boot.
- Some phones use multiple power presses for Emergency SOS (often 5 presses). If that conflicts, change `PRESSES_REQUIRED` in `PowerButtonService.kt`.
