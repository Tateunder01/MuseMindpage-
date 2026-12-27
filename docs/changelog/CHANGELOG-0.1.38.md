# MindPage 0.1.38

## Full-page AI translation
- Read-aloud translation now sends the complete extracted page to the AI translator in one request. Paragraphs and sentences are split only after translation for speech playback; no paragraph-by-paragraph translation or internal segment markers are used.
- Strengthened the translation prompt to explicitly prohibit independent segment translation and preserve page structure.
- Bumped translation cache keys so older segment-based translations are not silently reused.

## Read-aloud navigation
- Starting read-aloud no longer scrolls the PDF when the selected page is already visible.
- In continuous reading mode, automatic follow-scroll occurs only when the page being spoken is not currently visible.
- The first Back action while read-aloud is active now stops playback and keeps the current PDF open; a subsequent Back exits the reader.

## Validation
- Source-level checks completed. A full Android Gradle build still needs to be run in GitHub Actions or on a machine with the Gradle 8.9 distribution available.
