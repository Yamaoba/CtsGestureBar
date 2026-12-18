# CTS Gesture Bar

LSPosed module that opens Circle to Search with a long press on the
gesture bar.

Long-press the gesture bar and the module launches:

```
com.google.android.cts/com.google.android.cts.ui.activity.MainActivity
```

That app has to be installed separately. This module only provides the
trigger.

## How it works

Scope is SystemUI (`com.android.systemui`) only, libxposed API 101.

The module attaches long-press detection to the `home_handle` view and
also watches `dispatchTouchEvent` on the navigation bar root, because
in gesture navigation the handle child may never become the touch
target. Holding a still finger for 450 ms in the centre of the bar
opens CTS. Moving past touch slop cancels the long press, so swipe-up
home and quick-switch keep working.

The 3-button home long-press (`NavigationBar.onHomeLongClick`) is
redirected to CTS as well. Screen-pinning exit is left untouched, and
if CTS fails to start the original Assist action still runs.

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
5. Long-press the gesture bar.

Log tag is `CtsGestureBar`:

```bash
adb logcat -s CtsGestureBar
```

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
single source of truth for both build paths. Release notes are in
`CHANGELOG.md`.

## Known limits

- Landscape immersive mode uses a separate oriented handle window;
  long-press there is not hooked.
- If a ROM renamed `NavigationBar` or `home_handle`, the hooks log
  which one failed.
