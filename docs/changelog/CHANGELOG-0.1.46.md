# MindPage 0.1.46

## Pomodoro tomato
- Only shown on the PDF page (not in the library, Settings or Usage). The countdown itself keeps running everywhere
  (new `PomodoroTicker`), so phase changes and vibration are no longer missed while the tomato is hidden.
- Default spot is lower (112 dp from the top) so it no longer covers the top controls.
- Drag it anywhere; the spot is saved (as a fraction of the screen, so it survives rotation) and restored until you move
  it again. Settings -> Pomodoro: the old top-left/top-right chips were replaced by a "Reset" button.

## Back from Settings jumped to the first page
Cause: opening Settings removes the reader from the screen; coming back rebuilt it from `ReaderState.Open.startPage`,
which still held the page where the book was FIRST opened (progress was only written to the database). `startPage` /
`startOffset` are now updated on every progress save, so the reader returns to the exact page and scroll offset.

## Welcome tour
- Shown once: it is marked as completed the moment it appears (and survives rotation during the tour).
- "Welcome to MindPage" appears only on the first slide; every other slide is about one real use.
- New design: swipeable pages, icon badge, short description, check-mark highlights, a tip box about the API key, animated
  progress dots, Skip button; touches no longer leak through to the app underneath.

## Verification and limitations
- Gradle/Kotlin are not available in the review environment, so this version was not compiled here; changed files were
  checked for balanced brackets/quotes and imports were reviewed by hand. Run the CI build to confirm.
