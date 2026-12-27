# MindPage 0.1.51

## New: Smart Highlight (هایلایت هوشمند)
**Switch:** three-dot menu in the reader -> "Smart Highlight". While it is on, two more items appear there: remove the
Smart Highlights of this page, and clear all Smart Highlights of this document (asks for confirmation).

**Button:** a small translucent tab flush with the LEFT edge of the reading area, at its vertical centre (forced
left-to-right, so it stays on the left in Persian too; portrait and landscape). It shows a spinner while a page is analysed.

**How it works (one explicit tap = one request)**
1. The text layer of the visible page is read with the existing PDFium text engine (`pageText`).
2. If this page was analysed before and its text did not change (SHA-256 of the normalized text), the saved result is shown
   and NO request is sent. Nothing is ever sent on scroll or page change.
3. Otherwise ONE request goes through the existing `AiRouter` (same key rotation, model order, quota/rate-limit
   handling, error messages and attempt log; new task name `HIGHLIGHT`). The whole page is sent in that single request.
4. The answer must be exact excerpts with a score 1-5. Every excerpt is checked against the real page text (letters and
   digits compared, so line breaks, hyphenation and ligatures do not matter); reworded or invented excerpts are dropped.
5. Positions come from the PDF text layer (`mapSentences`, per-character boxes, one rectangle per line, so multi-line
   passages are exact). Nothing is estimated from character counts.
6. Results are saved in one small JSON file per document in `files/smart_highlights/` (page, text hash, passages, scores,
   rectangles) and reloaded when the document opens. Rectangles are normalized to the page, so they are right in any
   orientation or zoom.

**Colours (one place: `SmartHighlightColors`)**: 1 very light yellow, 2 light orange, 3 light pink, 4 medium pink, 5 soft red;
all translucent (alpha 35-45 %). They are drawn under the user's own highlights and notes.

**Separate from manual highlights:** different file, different list, different draw layer. Removing or clearing Smart
Highlights never touches the user's annotations. Turning the feature off hides the button and the Smart Highlights
(it is inactive) but deletes nothing; turning it on again shows them again.

**Feedback (toasts):** analysing (spinner), "N important passages highlighted", "No important passages found", the saved
result for an already analysed page, "no selectable text" for scanned pages, and the router's normal quota/network error text.

**Database changes: none** (no Room entity, no migration). `AiTask.HIGHLIGHT` was added to the enum and to the two places
that list every task.

## Fewer, larger Gemini requests (audit)
- Persian voice chunks: first ~300 characters (fast start), later ~1400 (about 90-110 s of audio, 2-3 requests per page).
- AI text repair / cleanup input limit 12 000 -> 30 000 characters (long pages are no longer skipped or cut).
- Chat context limit 6 000 -> 20 000 characters.
- Already one request per page for Gemini translation, summary and Smart Highlight (whole page in a single request).

## Tests
`SmartHighlightTest` (answer parsing incl. escapes, braces and code fences; text normalization; exact-excerpt check across
lines; colours translucent and distinct).

## Verification and limitations
- Gradle/Kotlin/Android SDK are not available in the review environment: this version has NOT been built, and the feature
  has not been run on a device (portrait/landscape, alignment, persistence were checked by reading the code only). Run the CI
  build and try a few pages before relying on it.
- Smart Highlight needs a text layer; scanned pages report "no selectable text" (OCR text has no coordinates).
