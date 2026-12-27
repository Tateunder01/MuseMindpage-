# MindPage 0.1.49

## "Quota finished" after only a few pages of read-aloud
What the code showed (read-aloud with the Persian/Gemini voice):
1. **Too many requests per page.** A page was cut into 110-400 character chunks, i.e. 7-9 speech requests per page, and
   the free daily quota of the Gemini voice models is very small (counted per model and project). With 5 keys a handful
   of pages is enough to use it up. Persian-voice chunks are now about twice as long (first chunk ~260 characters so
   playback still starts quickly, later chunks ~900): 3-4 requests per page. `TTS_CALL_MS` 45 s -> 75 s to match.
2. **Stop threw paid audio away.** `stop()` cancelled requests that were already on their way. The server still counted
   them, the audio was lost, and playing again asked for the same chunks again. In-flight requests now finish and are
   saved to disk (a new play joins the running request instead of starting another).
3. **Retry loops.** If preparing the next page failed, the 100 ms ticker started the same preparation again, over and
   over; and every failed chunk was retried over all keys x all models a second time. Now: 45 s back-off after a failed
   next-page preparation, and no second round when every key/model is out of quota or cooling down.
4. **A quota on one model blocked the whole key.** After a quota/rate-limit failure the key itself was put on cool-down
   until the reset, so a TTS model that ran out also stopped the key's text models (translation, explain...) and the
   other way round. Quota/rate limits are now tracked per (key, model) pair; only real key-wide trouble (server errors,
   timeouts) rests the whole key, and only for a short time.
5. **Exhausted pairs were asked again after every restart** (each refused call costs ~1.2 s of pacing, so a failure with
   5 keys x 5 models took about half a minute). Daily-quota cool-downs are now kept in the database until the reset.
6. **Wrong message.** Every Gemini 429 contains RESOURCE_EXHAUSTED and was shown as "daily quota finished", even a
   per-minute limit. Now only a real daily quota says so; a per-minute limit says "wait a few seconds". A 429 body that
   names a per-minute quota is a rate limit even if the word "daily" appears in it.

## Highlight while reading
- **Tables/diagram labels lit up although the voice skips them (translated audio).** The highlight was matched against the
  raw page text (with tables and labels) by character share. It is now matched only against the filtered source text
  that was translated, paragraph by paragraph when the paragraph counts agree (an error can no longer grow beyond one
  paragraph), over the whole page otherwise (`HighlightAlign`).
- Fuzzy sentence match (original-language reading): a span more than 1.35x the sentence length (other text sits between
  its first and last words in the PDF's text order) is no longer accepted; the old limit was 1.8x.
- **Highlight jumped after stop/seek/restart.** Right after a seek the player still reports the old position for a
  moment, so the highlight flashed on the first sentence of the chunk. The seek target is used until the player catches up.

## Tests
`HighlightAlignTest`, `QuotaClassificationTest`.

## Verification and limitations
- Gradle/Kotlin are not available in the review environment: this version was not compiled here. Changed files were
  checked for balanced brackets/quotes; the alignment arithmetic was checked by hand. Run the CI build to confirm.
- The real daily numbers of the free voice models are set by Google and change; the app cannot read them. If the voice
  quota is still too small, use a paid key for voice, add more keys, or enable the Edge fallback in Settings.
