# MindPage 0.1.31 — PDF reader interaction and annotation UI

## Changes
- Replaced the centered annotation edit dialog with a rounded Material 3 bottom sheet. It shows the selected annotation text, page number, editable note, copy action, and delete/save actions.
- Promoted the rendered page-grid overview to a dedicated icon in the top PDF toolbar; removed the duplicate item from the overflow menu.
- Replaced the external-browser dictionary launch with an in-app bottom sheet containing a WebView for the configured provider (Wiktionary, Cambridge, or Google).
- Added a finger-following circular loupe during long-press text selection and while dragging selection handles. The loupe renders a high-resolution crop from the relevant PDF page and disappears on release.
- Incremented Android version to 0.1.31 / versionCode 31.

## Verification
- Source-level review completed for the modified reader screen and Gradle version metadata.
- `./gradlew assembleDebug --offline` could not run because Gradle 8.9 is not cached. The wrapper attempted to download it from services.gradle.org, but network DNS resolution is unavailable in this environment.
- Therefore this archive is a source package, not a verified APK. Please build and test on an Android device, especially the loupe interaction and WebView dictionary content.
