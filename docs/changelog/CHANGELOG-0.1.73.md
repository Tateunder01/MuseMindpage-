# MindPage 0.1.73

## Figure crops (handout / range translation)
- A figure caption must now BEGIN its text block ("Figure 5.3 …"). An in-text mention at the end of a short intro sentence ("… as follows (Figure 5.3):") was mistaken for the caption, so the crop contained the paragraph instead of the picture (the five-finger hand of Figure 5.3). Such mentions are ignored now.
- Running headers with a page number or bar ("5.3 Plant Operations | 49", "54 | 5 Principles …") that sit a little lower than the page margin are excluded from the crop; a little more room is kept under the paragraph above.
- New edge clean-up after cropping: thin slivers of the previous paragraph's descenders, a clipped line of the next paragraph, a detached header line at the top, and specks / far-away narrow strips at the left and right edge are removed. Thin continuous frame lines of a figure are always kept, and nothing is removed if it would shrink the figure below 40%.

## Progress screen
- Handout and page-range translation open the full progress page again (same screen as single-page translate: phase text, timer, cancel with Back), then show the result with the Open-PDF button. The small bottom chip/banner is no longer shown.
- Regenerate on a range-translation result runs a range translation again.

Not compiled in the authoring environment: the GitHub Actions build is the real compile test.
