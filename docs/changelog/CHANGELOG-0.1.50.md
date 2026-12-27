# MindPage 0.1.50

## Where the Gemini voice quota really goes (found in the code)
1. **Every failed request was sent a second time.** In `GeminiProvider.synthesize` (voice) and in `generate` (text) any
   non-2xx answer - 429, 5xx, 400, 404 - and every text answer that came back empty or blocked was repeated at once with
   the key in the URL. That doubles the calls on every failure, and a blocked/empty text generation was paid twice.
   The second request is now only sent when it can help: an HTML page in place of JSON, or 401/403 (stripped header).
2. **A timeout started a cascade of paid requests.** Google keeps working on (and counts) a request after the app stops
   waiting. After a client-side timeout the same chunk was sent to the next model, then the next key, ... (up to 25
   requests for one chunk). A voice call now stops after 2 timeouts, the per-call wait is 110 s (the HTTP read limit is
   120 s) so slow connections/VPN do not time out early, and a timed-out chunk is not retried automatically.
3. **No more voice requests once the quota is gone.** New button on the read-aloud panel: "Continue with Edge until the quota
   resets (no Gemini requests)". It sends nothing to Gemini until midnight Pacific time. (Edge is the free Persian voice.)
4. Voice models that refuse a system instruction (400 "Developer instruction is not enabled") are retried once without
   the narrator direction instead of failing every chunk.

## The error is no longer a guess
- The 429 body is reduced to the facts that matter and put first: `[quotaId=... limit=... retry=...]`.
- The error card now ends with "Technical details": up to 4 lines `key label / model: KIND [quotaId limit retry] ...`.
- If Google reports `limit=0`, the message says the model has ZERO free quota for that key (never allowed), not
  "used up" - those two cases need different fixes (billing / another model vs. wait for the reset).
- The Usage screen (filter TTS) keeps the same facts for the last 100 attempts.

## Does reading keep generating audio?
By design reading continues page after page while it is PLAYING (preparing about one chunk ahead and the first two chunks
of the next page, in the last 75 s of a page). Pause, stop, leaving the reader, or the end of the book stop it. Nothing
is generated for the whole book at once. A pause does not start new requests; requests already on their way finish and
their audio is saved.

## Tests
`QuotaClassificationTest` extended (`quotaInfo`, `shouldRetryWithQueryKey`).

## Verification and limitations
- Gradle/Kotlin are not available in the review environment: this version was not compiled here. Changed files were
  checked for balanced brackets/quotes. Run the CI build to confirm.
- The free daily numbers of the voice models are set by Google; the app cannot read them. Use the Technical details to see
  whether a model is at zero or used up.
