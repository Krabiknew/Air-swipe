# Air Swipe (Android)

Swipe your phone without touching it: the front camera tracks your index finger
(Google MediaPipe hand landmarker) and an Accessibility Service performs the swipe
in whatever app is open.

## Get the app
Every push to `main` builds an APK with GitHub Actions and publishes it as a release.
On your phone open: `https://github.com/<you>/<repo>/releases/latest/download/AirSwipe.apk`

## Set up on the phone
1. Install the APK (allow "Install unknown apps" for your browser when asked).
2. Open Air Swipe → **Allow camera**.
3. **Open Accessibility settings** → Air Swipe → turn on.
   If it's greyed out: App info → ⋮ → *Allow restricted settings*, then try again.
4. **Start Air Swipe**, switch to any app, and flick your finger.
