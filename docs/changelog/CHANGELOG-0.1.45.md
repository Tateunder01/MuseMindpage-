# MindPage 0.1.45

## Translation (Google Translate path) - page structure no longer falls apart

Cause found in the code: the PDF text layer gives one text line per visual line, and Google Translate treats every
line break as a sentence boundary. A bullet that wrapped over 2-3 lines was therefore translated as 2-3 unrelated
fragments, and the continuation lines were then shown as separate paragraphs under the bullet.

- New `TextQuality.reflowForTranslation`: wrapped lines are joined back into real paragraphs / bullets / numbered items
  before translation (bullets, numbered items, bold headings and captions start new blocks; a short line that ends a
  sentence followed by a capitalised line starts a new paragraph; `instru-` + `mentation` is rejoined; Markdown tables
  and code are left untouched).
- Bullet markers are no longer sent to the endpoint and are put back after translation.
- Publisher download-stamp fragments that leaked into a line ("BFW tps://onlinel") are removed. Cause: the vertical
  stamp was detected by character advance > 0.002 of the page height, which narrow glyphs (l, i, t, /, :) do not reach,
  so the run was broken and short pieces survived. The threshold is now 0.0004, plus a text-level safety net
  (`TextQuality.stripWatermarkFragments`, Wiley/onlinelibrary-shaped fragments only).
- Running headers/footers such as "30 | 4 General Rules in Drawing of P&IDs" are dropped: geometry check (page number
  at one end of a line in the top/bottom 10% with a wide gap, because the bar is a drawing, not a character) plus a text
  check on the first/last lines.
- Cache versions bumped (page text v18, translation v19, content v12, segment v8, block v3) so old broken translations
  are not reused. Use "regenerate" on a page that was already translated if it still shows the old result.
- New unit tests: `TextQualityReflowTest`.

## Not changed
- Gemini AI translation path and its prompt, TTS/audio code, Pomodoro.

## Verification and limitations
- The Gradle/Kotlin compiler is not available in the review environment (no network), so this version was NOT compiled
  or unit-tested here. The reflow algorithm was checked with an equivalent Python model on a page of the P&ID book;
  the changed Kotlin files were checked for balanced brackets/quotes. Run the CI build to confirm.
