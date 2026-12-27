# MindPage 0.1.74

## Quiz
- Placeholder words such as "<question>", "<open-ended question>", "<option>" (also HTML-escaped or with invisible RTL marks) are removed from questions, options and answers; the prompt now forbids the characters < and >.
- A mixed (test + essay) quiz now shows a score for its multiple-choice part. Chosen answers are kept in memory per quiz, so rotating the phone (which rebuilds the screen) no longer wipes them.
- Question count: up to 40 (the dialog label said 1-20).

## Figure crops
- A paragraph printed BESIDE a figure (two-column layout, e.g. Figure 5.16 with text on its right) is no longer part of the crop: the crop stops at that paragraph.

## Reader
- The round floating play button now plays / pauses on tap; long-press opens the full player bar.
- Landscape: the player bar is shorter and limited in width, centred, so it does not cover the page, the side ribbon or the top bar.
- Generated handouts / translations are named "جزوه · <book> · ص a–b" (from the handout record) instead of the file name (letters and digits). The vertical name on the orange side ribbon is limited to the space between the page badge and the search icon, so it no longer overlaps the icon.

## Range translation
- Result is one continuous text: no "صفحهٔ N" headings, and a sentence that runs over a page break is joined.
- Much faster: pages are read one after another locally, then up to 3 pages are translated at the same time (results keep page order; a failure stops the rest).

Not compiled in the authoring environment: the GitHub Actions build is the real compile test.
