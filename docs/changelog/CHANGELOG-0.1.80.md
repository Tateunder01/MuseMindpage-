# MindPage 0.1.80

## Figures that were missing in handouts (Figure 6.7 / 6.8 / 6.9 of the P&ID book)
Cause found by reading the code against the screenshots:
1. **Wrong caption chosen (6.7).** The page holds two blocks that start with "Figure 6.7": the real caption ("Figure 6.7  Good and bad examples of showing pipe tags.", under the drawing) and a body sentence in the right column ("Figure 6.7 shows good and bad examples ..."). The first one in text order was taken, its "picture area" was one text line, and the figure was dropped silently.
2. **Drawing labels taken for running text (6.8 / 6.9).** The labels inside a vector drawing ("Destination P&ID no.", "Stream name", "Edge of P&ID sheet" ...) can be merged into one block of >= 10 words and >= 2 lines. That block was treated as a paragraph, the crop started below it and became smaller than the minimum area, so the figure was dropped.
3. **Figure on the neighbouring page.** Only the pages of the range were searched.

Fixes (all local, no AI is involved in cutting a picture):
- `PdfiumTextEngine.figureRegionEx` collects ALL candidate captions of a label, drops body sentences ("Figure N shows / is / can ...", "... نشان ..."), computes the crop for each and takes the one with the roomiest picture area.
- Running text is now recognised by words per line (>= 4.5 for >= 2 lines, or a single line of >= 12 words and >= 45% page width), so labels of a drawing no longer end the figure. If no crop is found, a second, more tolerant pass (>= 16 words, >= 3 lines) runs before giving up.
- `ensureCaptionMarkers` / `resolveFigures`: a figure that the text names is searched on the range pages first, then on the pages after (to+1, to+2) and before (from-1) the range.
- Range translation: a figure whose caption is on the page but is not named in the translated text is placed after the paragraph at the same relative height of the page (before, it was left out).

## Sentences that run over a page break (reading and translation)
- New `ai/PageFlow.kt`: decides whether a page ends in the middle of a sentence (running text without closing punctuation), whether the next page starts with the rest of it (not a heading / list item / table / caption; Latin: lower-case start, or the previous line ends in a comma, hyphen or connective word), and cuts the first sentence of the next page (abbreviations "Fig.", "e.g.", decimals are not sentence ends; a hyphenated word split by the page break is joined).
- `PageTextService.joinAcrossPages` appends that first sentence to the page that left it open and removes it from the next page; both sides use the same neighbour text (`flowBase`), so nothing is read or translated twice or lost. A page that consists of nothing but the fragment keeps it.
- Used by: range translation (before the pages are translated), single-page translation, and reading aloud (original and translation audio). For reading, only already known text of the previous page is used, so jumping into the middle of a book does not start OCR of the page before.
- Translation cache key marker "f1": translations made before this version are not reused (they were cut at the page border).

Not compiled in the authoring environment: the GitHub Actions build is the real compile test.
