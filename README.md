# Air Swipe (Android)

Use your phone without touching it. The front camera tracks your hand (Google MediaPipe hand
landmarker, on-device) and an Accessibility Service performs the action in whatever app is open.

## Gestures

| Gesture | Action |
|---|---|
| Flick hand left / right / up / down | Swipe the screen that way (swipe mode) |
| ✊ Fist, held | Back |
| 👍 Thumbs up, held | Home |
| ✌️ Peace sign, held | Double tap (like) |
| ✋ Open palm, held | Tap middle of screen (pause/play), swipe mode |
| 🤏 Pinch, held 1.5 s | Pause / resume Air Swipe |

**Air cursor mode:** a circle follows your hand. Pinch to tap, pinch-move-release to drag or scroll,
pinch and hold ~1 s to long press. Every gesture can be turned off in the app.

**Eye mode:** glance up / down / left / right and back to swipe that way, wink either eye to tap
the middle of the screen, close both eyes for 1 s to pause or resume. Uses MediaPipe's face
landmarker (irises + eyelids). Long looks and reading are ignored.

## Get the app
Every push to `main` runs the tests, builds an APK and publishes it as a release:
`https://github.com/Krabiknew/Air-swipe/releases/latest/download/AirSwipe.apk`

## Set up on the phone
1. Install the APK. If Play Protect blocks it, pause "Scan apps with Play Protect" in the Play Store while installing, then turn it back on.
2. Open Air Swipe → **Allow camera**.
3. **Open Accessibility settings** → Air Swipe → turn on.
   If it's greyed out: App info → ⋮ → *Allow restricted settings*, then try again.
4. **Start Air Swipe**, switch to any app, and use your hand.

## Code
- `engine/`: all gesture logic (hands: `GestureEngine`, eyes: `EyeEngine`) in plain Kotlin, with unit tests on simulated hands (`gradle :engine:test`).
- `app/`: camera + MediaPipe (`CameraService`), screen control and overlays (`SwipeService`), settings screen (`MainActivity`).
