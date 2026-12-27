# MindPage 0.1.30 — changes in this handoff

- Added a page overview dialog with rendered PDF thumbnails and direct navigation to a tapped page.
- Selection-toolbar translation now runs inside the reader through the currently configured translation engine (Google / AI / Auto), instead of copying the selection and launching Google Translate.
- Added a persistent dictionary-provider preference (Wiktionary / Cambridge / Google) in Settings; the Dic action opens the selected provider for the selected word.
- Existing annotation storage and rendering (highlights, underline, strikethrough, notes, and bookmarks) were retained.

## Verification status

The Android build could not be run in this environment because Gradle 8.9 was not cached and the environment could not resolve `services.gradle.org` (network unavailable). The archive is therefore a source handoff, not a verified APK.

## Not yet implemented

The finger-following magnifier/loupe shown in the reference screenshots has not been implemented in this revision. The current selection gesture and toolbar are retained; a proper loupe needs device-level interaction testing to ensure it tracks the actual touch position without breaking scrolling, handles, or zoom.
