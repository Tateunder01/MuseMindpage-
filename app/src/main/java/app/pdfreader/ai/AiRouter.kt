package app.pdfreader.ai

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/**
 * Robust AI Router:
 * - Configurable model ladders with priority order (TTS: gemini-3.8-flash-lite-tts -> ...; Text: gemini-2.5-flash-lite -> ...)
 * - Automatic attempt logging to Room (timing, tokens, outcome)
 * - Exponential backoff on transient errors (SERVER, TIMEOUT)
 * - No wasteful retries on permanent errors (400 BAD_REQUEST, 404 MODEL_UNAVAILABLE, INVALID_KEY)
 * - Fast fallback to next model in priority order
 * - Strict cooldowns on saturated models and keys
 */
class AiRouter(
    private val dao: AiDao,
    private val impls: Map<String, AiProvider>,
) {
    init {
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { dao.clearCooldowns() }
        }
    }

    sealed interface Outcome {
        class Ok(
            val text: String,
            val provider: String,
            val model: String,
            val audio: ByteArray? = null,
            val promptTokens: Int = 0,
            val candidatesTokens: Int = 0,
            val thoughtsTokens: Int = 0,
        ) : Outcome

        class Failed(val reason: Reason, val detail: String, val retryAtMs: Long? = null) : Outcome
    }

    enum class Reason { NOT_CONFIGURED, ALL_COOLING_DOWN, NETWORK, ALL_FAILED, TIMEOUT, CANCELLED }

    private companion object {
        const val CALL_MS = 90_000L
        const val SUMMARY_CALL_MS = 150_000L
        // Google keeps working on (and counts) a request even after we stop waiting for it, so the wait must be long enough
        // for a slow connection; the HTTP read timeout (120 s) is the real limit.
        const val TTS_CALL_MS = 110_000L
        /** A speech request that timed out twice in one call is not tried on yet another key/model: each try is billed. */
        const val MAX_TTS_TIMEOUTS = 2
        const val TOTAL_BUDGET_MS = 180_000L // 3 minutes total budget
        /** One broken connection must not end the whole request; this many failed models in one call does. */
        const val MAX_NETWORK_FAILS = 3
        const val MAX_BAD_REQUESTS = 4 // a 400 is often model-specific, so a few models are tried before giving up

        /** Gemini free-tier daily quota resets at midnight Pacific time; retrying every few minutes only wastes calls. */
        fun millisUntilDailyReset(now: Long = System.currentTimeMillis()): Long {
            val zone = java.time.ZoneId.of("America/Los_Angeles")
            val next = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1)
                .atStartOfDay(zone).toInstant().toEpochMilli()
            return (next - now).coerceIn(15 * 60_000L, 12 * 60 * 60_000L)
        }
    }

    private val stateLock = Mutex()
    // Several attempts may run at once (one per usable key, see parallelism()); the old limit of 2 with a
    // 1.2 s gap between starts made multi-key users wait as if they had one key.
    private val MAX_PARALLEL = 8
    /** Halved when the service says "too fast", and raised again one step at a time while requests succeed. */
    @Volatile private var pace = MAX_PARALLEL
    @Volatile private var paceChangedAt = 0L
    /** Requests actually running now; admission waits while this is at the current pace. */
    private val inFlight = java.util.concurrent.atomic.AtomicInteger(0)
    private val requestSlots = Semaphore(MAX_PARALLEL)
    private val requestPaceLock = Mutex()
    @Volatile private var lastRequestStartedAt = 0L
    private val pairCooldown = ConcurrentHashMap<String, Long>()

    /**
     * Cool-down of one (key, model) pair. A daily-quota cool-down is also kept in the database, so after the app is
     * restarted the exhausted pairs are not asked again (every refused call used to cost ~1.2 s of pacing, and
     * 5 keys x 5 models made a failure take half a minute).
     */
    private suspend fun pairCooldownUntil(pair: String): Long {
        pairCooldown[pair]?.let { return it }
        val stored = runCatching { dao.cached("quota_until|$pair")?.text?.toLongOrNull() }.getOrNull() ?: 0L
        if (stored > System.currentTimeMillis()) {
            pairCooldown[pair] = stored
            return stored
        }
        return 0L
    }

    private suspend fun rememberQuotaCooldown(pair: String, until: Long) {
        runCatching { dao.upsertCache(CacheEntity("quota_until|$pair", until.toString(), "", System.currentTimeMillis())) }
    }
    /** Round-robin cursor per provider so multiple API keys share load. */
    private val keyRotate = ConcurrentHashMap<String, Int>()
    /** Monotonic skip generation: requestSkip increments; each runWith captures its start gen. */
    private val skipGeneration = java.util.concurrent.atomic.AtomicLong(0)

    /** How many requests are worth sending at once: roughly one for every key that can be used now. */
    suspend fun parallelism(): Int {
        val now = System.currentTimeMillis()
        val keys = dao.providers().filter { it.enabled }.flatMap { dao.keysFor(it.id) }.count {
            it.status != KeyStatus.INVALID.name && it.status != KeyStatus.DISABLED.name && it.cooldownUntil <= now
        }
        return keys.coerceIn(1, pace)
    }

    fun requestSkipCurrentModel() {
        skipGeneration.incrementAndGet()
    }

    fun forceClearAllCooldowns() {
        pairCooldown.clear()
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { dao.clearCooldowns() }
        }
    }

    suspend fun run(
        cap: Capability,
        req: AiRequest,
        preferredModel: String = "",
        onModelActive: ((String) -> Unit)? = null,
        onPartial: ((String) -> Unit)? = null,
    ): Outcome = runWith(cap, req, preferredModel, onModelActive) { impl, baseUrl, model, secret ->
        impl.generate(baseUrl, model, secret, req, onPartial)
    }

    suspend fun synthesize(
        text: String,
        voice: String,
        preferredModel: String = "",
        onModelActive: ((String) -> Unit)? = null,
        style: String = "",
    ): Outcome = runWith(Capability.TTS, AiRequest(text, task = AiTask.TTS), preferredModel, onModelActive) { impl, baseUrl, model, secret ->
        impl.synthesize(baseUrl, model, secret, text, voice, style)
    }

    private suspend fun runWith(
        cap: Capability,
        req: AiRequest,
        preferredModel: String,
        onModelActive: ((String) -> Unit)?,
        call: suspend (AiProvider, String, String, String) -> AiResult,
    ): Outcome {
        var skipFloor = skipGeneration.get()
        val providers = dao.providers().filter { it.enabled }
        var configured = false
        var badRequests = 0
        var ttsTimeouts = 0
        var networkFails = 0
        var soonest = Long.MAX_VALUE
        val errors = mutableListOf<String>()
        val deadline = System.currentTimeMillis() + TOTAL_BUDGET_MS

        val perCallMs = when {
            cap == Capability.TTS -> TTS_CALL_MS
            req.task == AiTask.SUMMARIZE -> SUMMARY_CALL_MS
            else -> CALL_MS
        }

        fun expired() = System.currentTimeMillis() > deadline

        for (p in providers) {
            val impl = impls[p.type] ?: continue
            val models = orderedModels(p.id, cap, req.task, preferredModel)
            if (models.isEmpty()) continue

            val allKeys = dao.keysFor(p.id)
            val usableKeys = allKeys.filter { it.status != KeyStatus.INVALID.name && it.status != KeyStatus.DISABLED.name }
            val nowMs = System.currentTimeMillis()

            // Soft self-heal only: clear transient cooldowns (server/timeout), never wipe daily quota / rate-limit
            if (usableKeys.isNotEmpty() && usableKeys.all { it.cooldownUntil > nowMs }) {
                val hard = usableKeys.any {
                    it.status == KeyStatus.DAILY_QUOTA_EXCEEDED.name || it.status == KeyStatus.RATE_LIMITED.name
                }
                if (!hard) {
                    dao.clearCooldowns()
                }
            }

            // Rotate starting index so consecutive requests prefer different healthy keys.
            val allForProvider = dao.keysFor(p.id)
            // merge is atomic, so requests that start together take different keys.
            val startIdx = if (allForProvider.isEmpty()) 0 else (keyRotate.merge(p.id, 1) { old, one -> old + one }!! - 1) % allForProvider.size
            val rotatedKeys = if (allForProvider.isEmpty()) emptyList()
            else allForProvider.drop(startIdx) + allForProvider.take(startIdx)

            for (k in rotatedKeys) {
                if (expired()) return Outcome.Failed(Reason.TIMEOUT, "زمان کلی درخواست (۳ دقیقه) تمام شد.")
                if (k.status == KeyStatus.INVALID.name || k.status == KeyStatus.DISABLED.name) continue
                configured = true
                if (k.cooldownUntil > System.currentTimeMillis()) {
                    soonest = minOf(soonest, k.cooldownUntil)
                    continue
                }

                var keyDead = false
                var keySoonest = Long.MAX_VALUE
                val kinds = mutableSetOf<FailKind>()

                for (m in models) {
                    if (keyDead) break
                    val pair = "${k.id}|${m.modelName}"
                    val cd = pairCooldownUntil(pair)
                    if (cd > System.currentTimeMillis()) {
                        keySoonest = minOf(keySoonest, cd)
                        continue
                    }

                    onModelActive?.invoke(m.modelName)
                    var tries = 0
                    var rateRetried = false

                    while (true) {
                        if (expired()) return Outcome.Failed(Reason.TIMEOUT, "زمان کلی درخواست (۳ دقیقه) تمام شد.")
                        val skipNow = skipGeneration.get()
                        if (skipNow > skipFloor) {
                            skipFloor = skipNow
                            break
                        }

                        val secret = try {
                            SecretBox.decrypt(k.secret)
                        } catch (e: Exception) {
                            touch(k.id, false, FailKind.INVALID_KEY, "cannot decrypt")
                            keyDead = true
                            break
                        }

                        val attemptStart = System.currentTimeMillis()
                        val res: AiResult = requestSlots.withPermit {
                            // The pace is enforced here, not only when a caller asks parallelism():
                            // after a 429 halves it, requests already queued for this operation must
                            // also slow down instead of starting at the old width.
                            while (true) {
                                val running = inFlight.get()
                                if (running < pace && inFlight.compareAndSet(running, running + 1)) break
                                delay(200L)
                            }
                            try {
                                requestPaceLock.withLock {
                                    val waitMs = (150L - (System.currentTimeMillis() - lastRequestStartedAt)).coerceAtLeast(0L)
                                    if (waitMs > 0) delay(waitMs)
                                    lastRequestStartedAt = System.currentTimeMillis()
                                }
                                withTimeoutOrNull(perCallMs) {
                                    call(impl, p.baseUrl, m.modelName, secret)
                                } ?: AiResult.Fail(FailKind.TIMEOUT, "عدم پاسخ در زمان مقرر")
                            } finally {
                                inFlight.decrementAndGet()
                            }
                        }

                        if (res is AiResult.Ok) {
                            // Recover slowly: at most one step per 30 s, so a few successes in the
                            // same wave do not undo the halving and invite the next 429.
                            val nowMs2 = System.currentTimeMillis()
                            if (pace < MAX_PARALLEL && nowMs2 - paceChangedAt >= 30_000L) {
                                pace += 1
                                paceChangedAt = nowMs2
                            }
                        } else if (res is AiResult.Fail && res.kind == FailKind.RATE_LIMIT) {
                            pace = (pace / 2).coerceAtLeast(1)
                            paceChangedAt = System.currentTimeMillis()
                        }

                        val totalMs = System.currentTimeMillis() - attemptStart
                        val outcomeStr = if (res is AiResult.Ok) "OK" else (res as AiResult.Fail).kind.name

                        // Audit log to DB
                        dao.insertAttempt(
                            AiAttemptEntity(
                                timestamp = attemptStart,
                                task = req.task.name,
                                model = m.modelName,
                                keyLabel = k.label,
                                timeToFirstByteMs = totalMs,
                                totalTimeMs = totalMs,
                                outcome = outcomeStr,
                                promptTokens = if (res is AiResult.Ok) res.promptTokens else 0,
                                candidatesTokens = if (res is AiResult.Ok) res.candidatesTokens else 0,
                                thoughtsTokens = if (res is AiResult.Ok) res.thoughtsTokens else 0,
                                errorMessage = (res as? AiResult.Fail)?.detail?.take(250),
                            )
                        )

                        if (res is AiResult.Ok) {
                            touch(k.id, true, null, null)
                            if (pairCooldown.remove(pair) != null) rememberQuotaCooldown(pair, 0L)
                            return Outcome.Ok(
                                res.text, p.name, m.modelName, res.audio,
                                res.promptTokens, res.candidatesTokens, res.thoughtsTokens,
                            )
                        }

                        val fail = res as AiResult.Fail

                        // 404 Model Unavailable: retired or unsupported ID for key -> cooldown pair, fall through to next model
                        if (fail.kind == FailKind.MODEL_UNAVAILABLE) {
                            touch(k.id, false, fail.kind, fail.detail)
                            errors += "${m.modelName}: ${fail.kind} ${fail.detail.take(90)}"
                            val cdUntil = System.currentTimeMillis() + 2 * 60 * 60_000L
                            pairCooldown[pair] = cdUntil
                            break
                        }

                        // 400 Bad Request: payload error, log and break without locking the key
                        if (fail.kind == FailKind.BAD_REQUEST) {
                            touch(k.id, false, fail.kind, fail.detail)
                            errors += "${m.modelName}: ${fail.kind} ${fail.detail.take(160)}"
                            // Region / precondition errors are identical for every model: stop at once with a clear message.
                            val dl = fail.detail.lowercase()
                            if ("location is not supported" in dl || "failed_precondition" in dl) {
                                return Outcome.Failed(Reason.ALL_FAILED, errors.joinToString("\n"))
                            }
                            if (++badRequests >= MAX_BAD_REQUESTS) {
                                return Outcome.Failed(Reason.ALL_FAILED, errors.joinToString("\n"))
                            }
                            break
                        }

                        // Rate limit: 1 retry if retryAfter is short (<= 10s)
                        if (fail.kind == FailKind.RATE_LIMIT && !rateRetried && (fail.retryAfterMs ?: 6_000L) <= 10_000L) {
                            rateRetried = true
                            delay((fail.retryAfterMs ?: 5_000L).coerceIn(2_000L, 10_000L))
                            continue
                        }

                        // Transient (TIMEOUT/SERVER/NETWORK): one short retry, then the next model
                        // A TIMEOUT already cost a full call budget: move on to the next model instead of waiting again.
                        val transient = fail.kind == FailKind.SERVER
                        if (transient && tries < 1) {
                            val backoff = minOf(1_000L * (1L shl tries), 6_000L)
                            delay(backoff)
                            tries++
                            continue
                        }

                        touch(k.id, false, fail.kind, fail.detail)
                        errors += "${k.label}/${m.modelName}: ${fail.kind} ${fail.detail.take(170)}"
                        kinds += fail.kind
                        if (cap == Capability.TTS && fail.kind == FailKind.TIMEOUT && ++ttsTimeouts >= MAX_TTS_TIMEOUTS) {
                            return Outcome.Failed(Reason.TIMEOUT, errors.joinToString("\n"))
                        }
                        val now = System.currentTimeMillis()
                        val until = now + when (fail.kind) {
                            FailKind.DAILY_QUOTA -> millisUntilDailyReset(now)
                            FailKind.MODEL_UNAVAILABLE -> 2 * 60 * 60_000L
                            FailKind.BAD_REQUEST -> 0L
                            FailKind.RATE_LIMIT -> (fail.retryAfterMs ?: 15_000L).coerceIn(5_000L, 60_000L)
                            FailKind.SERVER -> 30_000L
                            FailKind.TIMEOUT, FailKind.NETWORK -> 8_000L
                            FailKind.BLOCKED, FailKind.EMPTY, FailKind.INVALID_KEY -> 0L
                        }

                        if (until > now) {
                            pairCooldown[pair] = until
                            if (fail.kind == FailKind.DAILY_QUOTA) rememberQuotaCooldown(pair, until)
                            keySoonest = minOf(keySoonest, until)
                        }

                        if (fail.kind == FailKind.INVALID_KEY) keyDead = true

                        if (fail.kind == FailKind.NETWORK) {
                            val detailLower = fail.detail.lowercase()
                            val isSocketReset = detailLower.contains("closed") || detailLower.contains("reset") || detailLower.contains("timeout") || detailLower.contains("broken pipe")
                            if (isSocketReset && tries < 1) {
                                tries++
                                delay(2000L)
                                continue
                            }
                            // Try another model before blaming the connection.
                            if (++networkFails >= MAX_NETWORK_FAILS) {
                                return Outcome.Failed(Reason.NETWORK, errors.joinToString("\n"))
                            }
                        }

                        break
                    }
                }

                if (!keyDead && keySoonest != Long.MAX_VALUE) {
                    // Lets the caller say when to try again, whatever the reason was.
                    soonest = minOf(soonest, keySoonest)
                    // 503 "high demand" belongs to one model: it must never rest the whole key (pair cool-downs are enough).
                    if (FailKind.TIMEOUT in kinds) {
                        // Real trouble with the key / connection: rest the whole key for a short while.
                        setKeyCooldown(k.id, KeyStatus.TEMPORARILY_UNAVAILABLE, keySoonest)
                    } else if (FailKind.DAILY_QUOTA in kinds || FailKind.RATE_LIMIT in kinds) {
                        // Quota and rate limits belong to a (key, model) pair, not to the whole key: a text model that is
                        // out of quota must not stop the TTS models of the same key (and the other way round). Only the
                        // status label is recorded; the pair cool-downs above do the actual skipping.
                        val status = if (FailKind.DAILY_QUOTA in kinds) KeyStatus.DAILY_QUOTA_EXCEEDED else KeyStatus.RATE_LIMITED
                        markKeyStatus(k.id, status)
                    }
                }
            }
        }

        return when {
            !configured && soonest == Long.MAX_VALUE -> Outcome.Failed(Reason.NOT_CONFIGURED, "")
            errors.isEmpty() && soonest != Long.MAX_VALUE -> Outcome.Failed(Reason.ALL_COOLING_DOWN, "", soonest)
            else -> Outcome.Failed(Reason.ALL_FAILED, errors.joinToString("\n"), soonest.takeIf { it != Long.MAX_VALUE })
        }
    }

    private suspend fun orderedModels(providerId: String, cap: Capability, task: AiTask, preferred: String): List<ModelEntity> {
        val list = dao.models()
            .filter { it.providerId == providerId && it.enabled && it.supports(cap) }
            .sortedBy { it.position }
        if (list.isEmpty()) return emptyList()

        if (preferred.isNotBlank()) {
            val pref = list.firstOrNull { it.modelName == preferred }
            if (pref != null) return listOf(pref) + list.filter { it !== pref }
        }

        val ladder = when {
            cap == Capability.TTS -> GeminiModels.TTS
            else -> GeminiModels.LITE_FIRST
        }

        return list.sortedBy { m ->
            val idx = ladder.indexOf(m.modelName)
            if (idx >= 0) idx else 1000 + m.position
        }
    }

    suspend fun test(keyId: String): String {
        val k = dao.key(keyId) ?: return "کلید پیدا نشد"
        val p = dao.provider(k.providerId) ?: return "provider پیدا نشد"
        val impl = impls[p.type] ?: return "نوع provider پشتیبانی نمی‌شود"
        val dbModels = dao.models().filter { it.providerId == p.id && it.enabled && it.supportsText }.sortedBy { it.position }
        // Always also try current public Gemini IDs so a stale DB model list cannot block the test.
        val names = LinkedHashSet<String>()
        dbModels.forEach { names += it.modelName }
        if (p.type == ProviderTypes.GEMINI) GeminiModels.TEXT.forEach { names += it }
        if (names.isEmpty()) return "ابتدا یک مدل متنی اضافه کنید"
        val secret = try { SecretBox.decrypt(k.secret) } catch (e: Exception) { return "رمزگشایی کلید ممکن نشد؛ کلید را دوباره وارد کنید" }

        // Allow re-testing a key previously marked INVALID (e.g. false positive from HTML/proxy).
        if (k.status == KeyStatus.INVALID.name || k.status == KeyStatus.TEMPORARILY_UNAVAILABLE.name) {
            dao.upsertKey(k.copy(status = KeyStatus.ACTIVE.name, cooldownUntil = 0, lastError = null))
        }

        var last = ""
        for (modelName in names) {
            val res = impl.generate(p.baseUrl, modelName, secret, AiRequest("Reply with the single word: OK"))
            if (res is AiResult.Ok) {
                touch(k.id, true, null, null)
                // Promote working model to top of DB list for future runs
                val existing = dbModels.firstOrNull { it.modelName == modelName }
                if (existing == null && p.type == ProviderTypes.GEMINI) {
                    dao.upsertModel(
                        ModelEntity(
                            id = "gemini-auto-$modelName",
                            providerId = p.id,
                            modelName = modelName,
                            supportsText = true,
                            supportsVision = true,
                            enabled = true,
                            position = 0,
                            supportsTts = false,
                        )
                    )
                }
                return "اتصال موفق بود ($modelName)"
            }
            val f = res as AiResult.Fail
            if (f.kind == FailKind.INVALID_KEY) {
                touch(k.id, false, f.kind, f.detail)
                return "کلید نامعتبر است: ${f.detail.take(120)}"
            }
            // Network / HTML / region errors must NOT permanently kill the key.
            last = "$modelName: ${f.kind} ${f.detail.take(160)}"
        }
        return "هیچ مدلی جواب نداد. آخرین خطا: $last"
    }

    private suspend fun touch(id: String, success: Boolean, kind: FailKind?, detail: String?) =
        stateLock.withLock {
            val k = dao.key(id) ?: return@withLock
            val now = System.currentTimeMillis()
            val today = LocalDate.now().toString()
            val sameDay = k.usageDay == today
            val requests = (if (sameDay) k.requestsToday else 0) + 1
            val errors = (if (sameDay) k.errorsToday else 0) + if (success) 0 else 1
            var status = k.status
            var cooldown = k.cooldownUntil
            if (success) {
                status = KeyStatus.ACTIVE.name
                cooldown = 0
            } else if (kind == FailKind.INVALID_KEY) {
                status = KeyStatus.INVALID.name
                cooldown = 0
            }
            dao.upsertKey(
                k.copy(
                    status = status, cooldownUntil = cooldown, usageDay = today,
                    requestsToday = requests, errorsToday = errors, lastUsedAt = now,
                    lastError = if (success) null else "$kind: ${detail.orEmpty()}".take(200),
                )
            )
        }

    private suspend fun markKeyStatus(id: String, status: KeyStatus) = stateLock.withLock {
        val k = dao.key(id) ?: return@withLock
        if (k.status == KeyStatus.INVALID.name || k.status == KeyStatus.DISABLED.name) return@withLock
        dao.upsertKey(k.copy(status = status.name))
    }

    private suspend fun setKeyCooldown(id: String, status: KeyStatus, until: Long) = stateLock.withLock {
        val k = dao.key(id) ?: return@withLock
        if (k.status == KeyStatus.INVALID.name || k.status == KeyStatus.DISABLED.name) return@withLock
        dao.upsertKey(k.copy(status = status.name, cooldownUntil = until))
    }
}
