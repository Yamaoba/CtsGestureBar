# Changelog

All notable changes to this project are documented here.
Versions follow [Semantic Versioning](https://semver.org/).

## [2.0.0] - 2026-12-15

### Changed

- Ported from the legacy Xposed API 82 entry to libxposed API 101
  (`META-INF/xposed/module.prop`, `java_init.list`, `scope.list`).
  The legacy entry was never loaded by modern frameworks.

### Added

- Restore Google as the default assistant a few seconds after SystemUI
  starts if a restart reset it.

## [1.1.0] - 2026-12-15

### Added

- Long-press detection on the navigation bar root
  (`dispatchTouchEvent`), in addition to the `home_handle` view.

## [1.0.0] - 2026-12-15

### Added

- Initial release: long-press the gesture bar to open
  `com.google.android.cts/.ui.activity.MainActivity`, with an in-app
  test button and 3-button home long-press support.
