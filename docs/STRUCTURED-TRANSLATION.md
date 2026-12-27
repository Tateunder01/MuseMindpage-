# MindPage — page-level structured translation

## Translation behavior

- The Gemini AI translation path receives the complete extracted page in a single text request. It does not translate paragraphs or segments independently.
- Translation instructions require the model to preserve reading order, paragraph boundaries, headings, numbered section titles, list nesting, formulas, and Markdown table rows/columns.
- Standalone headings are represented as bold Markdown on their own line. The result renderer recognizes those headings and displays them separately from the following paragraph.
- Figure captions and text that belongs only to diagrams, charts, P&ID drawings, and schematics are excluded from the requested main-body translation. In-text references such as “see Figure 5.23” remain part of the prose.
- Technical values and units are protected from semantic rewriting. Common PDF notation such as `m^3 h^{-1}` is normalized to `m³ h⁻¹` after Gemini returns the translation.
- Translation and extraction cache versions are bumped when the page-formatting behavior changes, preventing reuse of stale output.

## Audio cleanup

- Gemini audio cleanup still removes the distinct trailing noise bursts that caused crackle/static at clip boundaries.
- End trimming is more conservative: faint hiss is removed only after a longer quiet gap, a safety margin is kept before a detected burst, attached final sibilants are retained longer, and the fade-out is shorter so the last syllable is less likely to be clipped.

## Persian UI and help

- `ReaderTheme` applies RTL layout direction globally when the app language is Persian and LTR when it is English.
- Translation result blocks select direction based on their content; code and technical samples intentionally remain LTR.
- First-run onboarding and the API-key guide use right-aligned Persian text. The API-key guide now covers setup, key safety, adding/testing a key, and common API errors.

## CI artifact storage

- The APK workflow now requests one-day artifact retention to reduce repeated storage consumption.
- If the GitHub Actions storage quota is already full, old artifacts still need to be deleted manually in the repository's Actions artifacts/settings before a new artifact can upload.

## Verification and limitations

- The uploaded CI log for the previous 0.1.40 build shows `BUILD SUCCESSFUL`; the job failed afterward because GitHub Actions artifact storage quota was exhausted. This was not a Kotlin/Gradle compilation failure.
- The audio cleanup code was compiled independently with `kotlinc` and exercised with synthetic clips: the trailing noise-burst test retained the same duration as clean speech, and a final sibilant tail was retained.
- Kotlin syntax/parser checks were run for the changed Android source files. Full Android Gradle compilation and the complete unit-test suite could not be run in this environment because Gradle 8.9 is not cached and network access to `services.gradle.org` is unavailable.
- Translation layout is semantic Markdown/flow layout. It preserves document structure, but does not promise pixel-identical placement over the original PDF page.
