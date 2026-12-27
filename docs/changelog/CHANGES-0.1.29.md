# MindPage 0.1.29 — changes

Playback notification
- Minimal media notification: the book name and three buttons — back 10 s, play/pause, forward 10 s.
  The old page/sentence text and the previous/next/close buttons are gone. Swiping the notification away stops reading.
- Lock-screen / headset rewind and fast-forward also jump 10 s.

Handouts (جزوه)
- The handout name is the real book name (before it was the raw content-URI fragment, e.g. "msf%3A1000…").
  Library title: "جزوه · <book> · ص a–b"; the PDF banner shows the book name and the page range.
- PDF text cleanup: LaTeX ($..$, \frac{a}{b}, Q_{Low}) becomes readable text, `backticks` / *italic* / > quote marks
  are removed, numbered items are no longer drawn as "• 1.", "#### " headings and "• " bullets are recognised.
- The footer says "Page N" for non-RTL handouts.

Settings
- App language and all language pickers are collapsed fields with a down arrow; tapping opens a compact multi-column grid.
- Handout size chips (Compact / Medium / Full) now share one line and no longer overflow the dialog.
- Three per-tool language settings (fixed once set): Vocabulary meaning (default Persian), Grammar explanation
  (default Persian), Questions of quiz & exercises (default English). The grammar prompt no longer leaks the handout language code.
- Quiz/exercises in Study Mode follow the questions language and lay out left-to-right for LTR languages. A quiz started
  from the normal More menu still follows the interface language. Study cache key bumped (study_v8).

Version 0.1.29 (code 29).
