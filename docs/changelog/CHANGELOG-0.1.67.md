# MindPage 0.1.67

- Figure crops: side-by-side figures (e.g. Figure 5.1 | 5.2) are no longer cut through the drawing. The cut now falls on an empty vertical strip of the real page; the old caption-centre guess is only a fallback. A little more room is kept under the caption so the frame line is not sliced.
- Handout: after pressing Start the dialog closes and the handout is made in the background. A small banner shows progress, then "handout for pages X to Y is ready" (with an Open button) or the exact reason of a failure.
- New: translate a page range (More menu > "Translate a page range"). Runs in the background like the handout, with figures and tables of those pages placed next to the paragraph that mentions them (a table is cut out of the book unless the translation already rebuilt it as a table). The result is a PDF listed in the library under "Translations" next to "Handouts". reader.db goes to v3 (new `kind` column, migration included).
- Quiz: a quiz made only of multiple-choice questions now shows a score (x of n, percent, out of 20) after the last answer.
- Sleep timer: the explanatory text is removed, the preset chips are laid out properly (the 60-minute chip was squeezed into a tall sliver), and the player bar shows a timer icon with a highlighted pill and the time left while it runs.

Not verified here: the project could not be compiled in the authoring environment (no Gradle/Kotlin). Brackets were checked; the GitHub Actions build is the real compile test.
