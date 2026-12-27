# MindPage 0.1.32

## Build fix
- Fixed the Kotlin compilation error in `ReaderScreen.kt` by importing `kotlinx.coroutines.withContext`, used by the PDF selection magnifier's `produceState` coroutine.

## Notes
- This release addresses the compile errors reported at line 1169 of `ReaderScreen.kt`.
- A full Gradle build could not be run in the current environment because the Gradle 8.9 distribution could not be downloaded (`services.gradle.org` DNS/network unavailable).
