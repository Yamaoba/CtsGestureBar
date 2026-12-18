# CTS Gesture Bar

LSPosed module that opens Circle to Search with a long press on the
bottom of the screen.

Long-press the gesture bar area and the module launches:

```
com.google.android.cts/com.google.android.cts.ui.activity.MainActivity
```

That app has to be installed separately. This module only provides the
trigger.

## How it works

Scope is SystemUI (`com.android.systemui`) only, libxposed API 101.

In gesture navigation the navigation bar window does not reliably
receive the touch on the pill, so the module watches the raw gesture
input stream from inside SystemUI through
`InputManager.monitorGestureInput`. It only monitors the stream and
never pilfers pointers, so swipe-up home, quick-switch and back
gestures behave as usual. Holding a still finger for 450 ms in the
bottom strip (44 dp high, centre half of the screen) opens CTS.
Moving past touch slop cancels the long press.

There are two fallback triggers: a long-press listener on the
`home_handle` view and the navigation bar root, and the 3-button home
long-press (`NavigationBar.onHomeLongClick`).

The module also restores Google as the default assistant a few seconds
after SystemUI starts, for ROMs where a restart resets it. It only
does this when the Google voice interaction service is present.

## Install

1. Build and install the APK (see below).
2. Open the app and tap **Test: launch CTS now**. If CTS does not open
   from there, the problem is the CTS app itself, not the trigger. The
   screen also shows whether the CTS activity was found and which
   assistant is currently set.
3. Enable the module in LSPosed and set the scope to **SystemUI**.
4. Reboot, or restart SystemUI.
5. Long-press the bottom centre of the screen.

Log tag is `CtsGestureBar`:

```bash
adb logcat -s CtsGestureBar
```

A working setup logs `Bottom-area input monitor started` after boot
and `Bottom-area touch down` when the bottom area is touched.

## Build

Manual build, no Gradle required. Needs JDK 17 and the Android SDK
(platform android-34, build-tools 34.0.0):

```bash
bash build.sh
```

The APK lands in `app/build/outputs/apk/debug/app-debug.apk`, signed
with a local debug keystore that is generated on first build and kept
out of git.

Gradle files are included for Android Studio. The libxposed API is a
compile-only dependency (`io.github.libxposed:api:101.0.0`); the
framework provides it at runtime.

## Versioning

`VERSION_CODE` and `VERSION_NAME` in `gradle.properties` are the
single source of truth for both build paths. To cut a release:

1. Bump both values in `gradle.properties`.
2. Add an entry to `CHANGELOG.md`.
3. Build, copy the APK to `releases/CtsGestureBar-vX.Y.Z.apk`, and
   refresh `releases/SHA256SUMS`.
4. Commit with a Conventional Commit message and tag it:

   ```bash
   git tag -a vX.Y.Z -m "CtsGestureBar vX.Y.Z"
   ```

## Known limits

- Landscape immersive mode uses a separate oriented handle window;
  long-press there is not hooked.
- If a ROM renamed `NavigationBar` or `home_handle`, the fallback
  hooks log which one failed. The bottom-area monitor does not depend
  on those names.
