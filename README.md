<div align="center">

`━━━━━━━━━━━━━━━━━━━━`

## CTS Gesture Bar

**Hold the pill. Search the screen.**

An LSPosed module that opens Circle to Search from a long press
on the bottom of the screen.

[![Version](https://img.shields.io/badge/version-3.0.0-2563eb?style=flat-square)](CHANGELOG.md)
[![Build](https://github.com/Yamaoba/CtsGestureBar/actions/workflows/build.yml/badge.svg?style=flat-square)](https://github.com/Yamaoba/CtsGestureBar/actions/workflows/build.yml)
[![LSPosed API](https://img.shields.io/badge/libxposed-API%20101-7c3aed?style=flat-square)](#how-it-works)
[![Android](https://img.shields.io/badge/Android-10%2B-3ddc84?style=flat-square&logo=android&logoColor=white)](#install)
[![Scope](https://img.shields.io/badge/scope-SystemUI-555555?style=flat-square)](#install)

[**How it works**](#how-it-works) · [**Install**](#install) ·
[**Build**](#build) · [**Versioning**](#versioning) ·
[**Known limits**](#known-limits)

</div>

---

Press and hold the bottom centre of the screen for about half a
second. Circle to Search opens.

CTS itself is a separate app, so install that first. This module
catches the hold and launches:

```text
com.google.android.cts/com.google.android.cts.ui.activity.MainActivity
```

## 🧠 How it works

Scope is SystemUI (`com.android.systemui`) only, on libxposed API 101.

The navigation bar window does not reliably get touches on the pill
in gesture navigation. The launcher's input monitor usually owns that
stream. So the module watches the raw gesture stream from inside
SystemUI through `InputManager.monitorGestureInput`, much like
Quickstep does.

It monitors the stream and leaves the pointers alone. Swipe up for
home, quick-switch, and edge back keep working as they did before.

| | |
|---|---|
| 👆 **Trigger** | A still finger held for 450 ms |
| 📍 **Area** | Bottom 44 dp of the screen, centre half of the width |
| ↩️ **Cancel** | Moving past touch slop, lifting the finger, or a cancelled touch |
| 🎯 **Target** | `com.google.android.cts/.ui.activity.MainActivity` |

The corners stay out of the trigger area on purpose. That keeps the
assistant corner gesture and edge back out of the way.

Two older triggers are still in place as fallbacks: a long-press
listener on the `home_handle` view and the navigation bar root, plus
the 3-button home long-press through
`NavigationBar.onHomeLongClick`.

> [!NOTE]
> Some ROMs reset the default assistant after a restart. A few
> seconds after SystemUI starts, the module checks the assistant
> setting and puts Google back when the Google voice interaction
> service is present.

## 📲 Install

1. Build and install the APK. The build steps are below.
2. Open the app and tap **Test: launch CTS now**.
3. Enable the module in LSPosed. Set the scope to **SystemUI**.
4. Reboot, or restart SystemUI.
5. Long-press the bottom centre of the screen.

If the test button cannot open CTS, fix that before touching the
gesture setup. The app screen shows whether the CTS activity was
found, whether it is exported, and which assistant is currently set.

The log tag is `CtsGestureBar`:

```bash
adb logcat -s CtsGestureBar
```

After boot you should see `Bottom-area input monitor started`.
Touching the bottom area should then log `Bottom-area touch down`.
If the first line never appears, the module is probably not loading
into SystemUI at all. Check that it is enabled and that SystemUI is
still ticked in its scope.

## 🛠 Build

You need JDK 17 and the Android SDK, with platform android-34 and
build-tools 34.0.0. Gradle is optional:

```bash
bash build.sh
```

The APK lands in `app/build/outputs/apk/debug/app-debug.apk`. The
script signs it with a local debug keystore, generated on the first
build and kept out of git, so later builds install over the old one.

GitHub Actions builds the APK on every push to `main` and every
pull request, then keeps it as a workflow artifact with a
`SHA256SUMS` file. Pushing a version tag such as `v3.0.0` also
publishes a GitHub release with that APK attached. The tag has to
match `VERSION_NAME` in `gradle.properties`.

For a stable signing key in CI, add the keystore as a repository
secret named `KEYSTORE_BASE64`. Without it, each run generates a
temporary debug key, and that APK will not install over a copy
signed with a different key.

Android Studio works too. The Gradle files are in the repo, and the
libxposed API is a compile-only dependency
(`io.github.libxposed:api:101.0.0`). LSPosed provides it at runtime.

## 🏷 Versioning

`VERSION_CODE` and `VERSION_NAME` in `gradle.properties` feed both
build paths. That file is the one place to change.

To cut a release:

1. Bump both values in `gradle.properties`.
2. Add the release notes to `CHANGELOG.md`.
3. Build the APK, copy it to `releases/CtsGestureBar-vX.Y.Z.apk`,
   and refresh `releases/SHA256SUMS`.
4. Commit it with a Conventional Commit message, then tag it:

   ```bash
   git tag -a vX.Y.Z -m "CtsGestureBar vX.Y.Z"
   ```

## ⚠️ Known limits

- Landscape immersive mode uses a separate oriented handle window.
  Long-pressing there does nothing yet.
- A ROM may rename `NavigationBar` or `home_handle`. The fallback
  hooks log which name they could not find. The bottom-area monitor
  does not depend on either name.

<div align="center">

`━━━━━━━━━━━━━━━━━━━━`

</div>
