# MindPage 0.1.75

## Reader / OCR - scanned pages with a small typed text layer (any book)
- Problem: many scanned books carry a small typed text layer on top of the page image (channel/library stamps, page numbers, a few words). That layer looked "clean", so OCR was skipped and only the stamp was read; the image text (the whole book page) was ignored.
- General fix (no list of stamps): `PageTextService.layerMissesPageContent()` renders the page at 400 px, finds the ink (pixels clearly darker than the paper) and checks how much of it lies inside the character boxes of the text layer (`PdfiumTextEngine.charBoxes`). If most ink (>= 55%) is NOT covered by the text layer and the layer is short (<= 1500 letters/digits), the layer does not represent the page and OCR runs instead. PDFs whose text layer covers the page (born-digital, or scanner invisible-OCR layers) still use the fast text layer. If OCR finds nothing, the typed layer is used as before.
- `ReadAloudController`: the geometry-based speech layer replaces the extracted text only when that text came from the PDF layer. Before, it could overwrite the OCR text of such a page with the stamp again.
- Typed-text-only OCR mode is unchanged (never OCRs).
- Extra: `TextQuality.stripChannelHandles()` removes "@handle" stamps from layers and OCR output so they are not read aloud.
- Extraction cache key bumped (v19 -> v20) so old cached "stamp only" results are not reused.

## Stray numbers at the start of a page (Persian books)
- `stripPageFurniture` only recognised ASCII page numbers ([0-9]), so a Persian page number ("۲۳"), "- ۲۳ -" or a lone "۱۳۹۱" stayed in the text and was spoken. Now any digit system (\p{Nd}) and decorated page numbers are dropped.
- `isLatinIdStamp()`: on a page written in Arabic script, short id-like Latin lines (letters+digits / hyphens, e.g. "voicelaw5040-iranvoicelaw" even when OCR lost the "@") are dropped; this is where a number like "5040" came from.
- `readingBodyCleanup`: lone footnote numbers in any digit system are dropped as well.

- `isGarbageNumericLine()`: on an Arabic-script page, a line without Arabic letters that is mostly digits / Latin look-alikes of Persian digits (e.g. "V 2 601Y30V0106127 -20V5040 01661 0IV)(", the OCR of the page-number + stamp line or the rotated side tab) is dropped. Seen in a real screenshot of the reader.
- Cache key v20 -> v21: pages OCRed by the previous build keep the garbage line in the cache, so the new build must not reuse them.

## 0.1.78: complete OCR + "AI re-read"
- Local Persian OCR (`LocalOcr.recognizePersian`): the page is prepared first (uneven lighting flattened, long vertical/horizontal rules and the big black side tab painted white), then read with BOTH automatic layout and single-block layout; the pass that recovered more Persian letters wins. Automatic layout used to drop whole blocks (e.g. a bold bullet heading + paragraph) when a rule / side tab / stamp line confused column detection.
- AI re-read (`PageTextService.aiRereadPage`, `Prompts.buildVisionReread`): when AI is used for a scanned page (Auto below the quality threshold, "OCR with AI", or local + AI correction) the vision model now receives the PAGE IMAGE plus the local OCR text as a draft and returns the complete, corrected reading text (missing headings/bullets/paragraphs restored, side tab, headers, page numbers and stamps left out, footnotes kept at the end). The old behaviour (text-only cleanup that could not restore missing text) remains as fallback when no vision model/network is available or the answer looks wrong (empty / much shorter than a healthy draft).
- Cache key v21 -> v22.

## 0.1.79: regression fix (typed handouts with figures were OCRed)
- `layerMissesPageContent` fired on typed pages that contain big figures: the figure's ink lies outside the text boxes, so the page looked "scanned", local OCR ran and only the figure labels were read. Now (1) a layer with >= 150 real letters (after removing stamps) is a typed page and is always trusted, (2) the uncovered ink must additionally form >= 8 separate text-line bands (scanned text page: ~22 bands; a figure: ~3), (3) the check renders at 600 px. Cache key v23.

Not compiled in the authoring environment: the GitHub Actions build is the real compile test.
