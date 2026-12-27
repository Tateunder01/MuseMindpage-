# MindPage 0.1.47

## Tap-a-paragraph translation card covered only one line
Cause: in `PdfiumTextEngine.buildBlocks` a line that starts further right than the line above counted as "indented: new
paragraph". A bullet has a hanging indent (its wrapped lines start right of the bullet), so every wrapped bullet was cut
into separate paragraphs and the card translated only the last line. List items now continue on lines aligned with the
text of the item; first-line indents of normal paragraphs still start a new paragraph. A bullet mark glued to its word
("•Text") is recognised too.

## Persian voice (Gemini TTS)
Cause: the voice received the raw text with no language/style hint, so acronyms, equipment tags, Latin digits and symbols
pulled it towards an English accent, and "می شود / کتاب ها" were read as loose words.
- `PersianSpeech.prepare` (speech only; displayed text and highlighting are unchanged): acronyms spelled the Persian way
  (BFW -> بی اف دبلیو, P&ID -> پی اند آی دی), tags (P-125A -> پی ۱۲۵ ای), Persian digits, "3.5" -> "۳ ممیز ۵", "20%" -> "۲۰ درصد",
  degrees, links dropped, Markdown marks removed, half-space fixed.
- A short narrator direction ("natural, warm, standard Tehrani accent, like an audiobook") is placed before the text for
  Gemini only. New switch in Settings -> audio fallbacks: "More natural Persian voice"; turn it off if the narrator ever
  speaks the direction aloud.
- Audio cache version bumped (tts v6, plan v12), so audio is regenerated with the new preparation (uses TTS quota once).

## Translation quality
- `PersianPolish` (all engines, Persian target only): "می شود" -> "می‌شود", "کتاب ها" -> "کتاب‌ها", "خانه ی" -> "خانه‌ی",
  Arabic ي/ك -> ی/ک, Persian punctuation (، ؛ ؟) inside Persian sentences. Tables and Latin text are not touched.
- Gemini prompts (page and segment) got a Persian quality rule block: idiomatic Iranian Persian, textbook terminology,
  consistent terms, English in parentheses only for unfamiliar terms, half-space, Persian punctuation, acronyms unchanged.
- Translation cache versions bumped (page v20, content v13, segment v9, google segment v9, block v4).

## Pomodoro
- Time and round number are drawn on one canvas and centred by real glyph bounds: the time sits in the middle of the
  tomato body (not the whole box), the round number in the middle of its badge.

## Welcome tour
- New second slide "First things first: the API key" with highlights, an AI-assistant suggestion (with a ready question
  to ask), a short warning about what works without a key, and a button that closes the tour and opens Settings with the
  API-key help card expanded and scrolled into view. The last slide repeats a short reminder.

## Verification and limitations
- Gradle/Kotlin are not available in the review environment, so this version was not compiled here. Changed files were
  checked for balanced brackets, the new Persian helpers were checked with equivalent Python models, and unit tests were
  added (`PersianPolishTest`, `PersianSpeechTest`). Run the CI build to confirm.
