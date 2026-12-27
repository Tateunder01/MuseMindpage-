package app.pdfreader.ai

import android.content.Context
import app.pdfreader.tts.NRect
import app.pdfreader.tts.PdfiumTextEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** One highlighted passage: its exact text, its importance (1..5) and where it sits (normalized page coordinates). */
class SmartHl(val text: String, val score: Int, val rects: List<NRect>)

/** The Smart Highlights of one page. [hash] identifies the page text they were made from. */
class SmartPage(val page: Int, val hash: String, val created: Long, val items: List<SmartHl>)

/** The importance colour scale. One place only, so the page, the legend and the messages can never disagree. */
object SmartHighlightColors {
    /** ARGB, always translucent so the text underneath stays fully readable. */
    fun color(score: Int): Int = when (score.coerceIn(1, 5)) {
        1 -> 0x59FFF59D.toInt() // very light yellow: minor useful information
        2 -> 0x66FFCC80.toInt() // light orange: useful supporting information
        3 -> 0x66F8BBD0.toInt() // light pink: important concept
        4 -> 0x73F06292.toInt() // medium / deep pink: very important information
        else -> 0x73EF5350.toInt() // soft red: critical information
    }
}

internal class RawHighlight(val text: String, val score: Int)

/** Reads the model's answer. Written without a JSON library on purpose: it must also cope with slightly broken output. */
internal object SmartHighlightParser {
    private val scoreFirst = Regex("\"score\"\\s*:\\s*\"?(\\d+)\"?\\s*,\\s*\"text\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
    private val textFirst = Regex("\"text\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"\\s*,\\s*\"score\"\\s*:\\s*\"?(\\d+)\"?")
    private val noItems = Regex("\\[\\s*\\]")

    /** The passages in the answer; an empty list when the model says there are none; null when the answer cannot be read. */
    fun parse(raw: String): List<RawHighlight>? {
        val found = ArrayList<Pair<Int, RawHighlight>>()
        for (m in scoreFirst.findAll(raw)) {
            found += m.range.first to RawHighlight(unescape(m.groupValues[2]), m.groupValues[1].toIntOrNull() ?: 3)
        }
        for (m in textFirst.findAll(raw)) {
            found += m.range.first to RawHighlight(unescape(m.groupValues[1]), m.groupValues[2].toIntOrNull() ?: 3)
        }
        if (found.isNotEmpty()) return found.sortedBy { it.first }.map { it.second }
        return if (noItems.containsMatchIn(raw)) emptyList() else null
    }

    private fun unescape(s: String): String {
        if (!s.contains('\\')) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c != '\\' || i + 1 >= s.length) { sb.append(c); i++; continue }
            when (val n = s[i + 1]) {
                'n', 'r', 't' -> { sb.append(' '); i += 2 }
                'b', 'f' -> { i += 2 }
                'u' -> {
                    val hex = if (i + 6 <= s.length) s.substring(i + 2, i + 6) else ""
                    val code = hex.toIntOrNull(16)
                    if (code != null) { sb.append(code.toChar()); i += 6 } else { sb.append(n); i += 2 }
                }
                else -> { sb.append(n); i += 2 } // \" \\ \/
            }
        }
        return sb.toString()
    }

    /** Letters and digits only, lower case, ligatures expanded: two texts that differ only in spacing, hyphenation or punctuation compare equal. */
    fun norm(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) {
            when (c) {
                '\uFB00' -> sb.append("ff")
                '\uFB01' -> sb.append("fi")
                '\uFB02' -> sb.append("fl")
                '\uFB03' -> sb.append("ffi")
                '\uFB04' -> sb.append("ffl")
                '\u064A' -> sb.append('\u06CC')
                '\u0643' -> sb.append('\u06A9')
                else -> if (c.isLetterOrDigit()) sb.append(c.lowercaseChar())
            }
        }
        return sb.toString()
    }
}

/**
 * Smart Highlight: one explicit AI request per page (never automatic), the answer is checked against the real text
 * of the page, positioned with the PDF text layer (never estimated) and saved in one small JSON file per document,
 * next to - and completely separate from - the user's own highlights. Nothing here touches the database.
 */
class SmartHighlightService(
    private val router: AiRouter,
    private val texts: PageTextService,
    private val engine: PdfiumTextEngine,
    private val settings: SettingsRepo,
    context: Context,
) {
    sealed interface Result {
        /** [fromCache]: the saved result of an unchanged page; no request was sent. */
        class Done(val page: SmartPage, val fromCache: Boolean) : Result
        class Failed(val message: String) : Result
        /** The page has no selectable text (a scan): there is nothing to position a highlight on. */
        object NoText : Result
    }

    private val dir = File(context.applicationContext.filesDir, "smart_highlights").also { it.mkdirs() }
    private val mutex = Mutex()
    // Owned here, not by the screen: leaving the reader while a page is analysed must not throw the paid answer away.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val running = ConcurrentHashMap<String, Deferred<Result>>()

    private fun fileFor(uri: String) = File(dir, sha256(uri) + ".json")

    suspend fun load(uri: String): Map<Int, SmartPage> = mutex.withLock { readLocked(uri) }

    suspend fun removePage(uri: String, page: Int): Map<Int, SmartPage> = mutex.withLock {
        val pages = readLocked(uri)
        pages.remove(page)
        writeLocked(uri, pages)
        pages
    }

    suspend fun clear(uri: String) = mutex.withLock {
        withContext(Dispatchers.IO) { runCatching { fileFor(uri).delete() } }
        Unit
    }

    /**
     * Analyses one page. A page whose text did not change since the last analysis is answered from the saved result.
     * Calling it again while the same page is still being analysed joins the running request instead of sending another.
     */
    suspend fun analyze(uri: String, page: Int): Result {
        val key = "$uri|$page"
        val job = scope.async(start = CoroutineStart.LAZY) {
            try { doAnalyze(uri, page) } finally { running.remove(key) }
        }
        val existing = running.putIfAbsent(key, job)
        val use = existing ?: job
        if (existing == null) job.start() else job.cancel()
        return use.await()
    }

    private suspend fun doAnalyze(uri: String, page: Int): Result {
        val text = engine.pageText(uri, page)
        if (text.isNullOrBlank() || text.count { it.isLetter() } < 40) return Result.NoText
        val pageNorm = SmartHighlightParser.norm(text)
        val hash = sha256(pageNorm)

        mutex.withLock { readLocked(uri)[page] }?.let { saved ->
            if (saved.hash == hash) return Result.Done(saved, fromCache = true)
        }

        val s = settings.state.value
        val isFa = s.appLanguage != "en"
        val outcome = router.run(Capability.TEXT, Prompts.smartHighlight(text.take(MAX_PAGE_CHARS)), s.preferredModel)
        val ok = outcome as? AiRouter.Outcome.Ok
            ?: return Result.Failed(texts.describe(outcome as AiRouter.Outcome.Failed, isFa))

        val raw = SmartHighlightParser.parse(ok.text)
            ?: return Result.Failed(
                if (isFa) "پاسخ هوش مصنوعی قابل خواندن نبود. دوباره امتحان کنید."
                else "The AI answer could not be read. Try again.",
            )

        val kept = ArrayList<Triple<Int, String, SmartHl>>() // position in the page text, normalized text, item
        var engineFailures = 0
        for (r in raw.take(MAX_PASSAGES)) {
            val n = SmartHighlightParser.norm(r.text)
            if (n.length < MIN_NORM_LENGTH) continue
            // Only exact excerpts of this page are accepted; anything reworded or invented is dropped.
            if (!pageNorm.contains(n)) continue
            val map = engine.mapSentences(uri, page, listOf(r.text))
            if (map == null) { engineFailures++; continue }
            val rects = map.rects.firstOrNull().orEmpty()
            if (rects.isEmpty()) continue
            val pos = map.ranges.firstOrNull()?.first ?: pageNorm.indexOf(n)
            kept += Triple(pos, n, SmartHl(r.text.trim(), r.score.coerceIn(1, 5), rects))
        }
        if (kept.isEmpty() && raw.isNotEmpty() && engineFailures > 0) {
            return Result.Failed(
                (if (isFa) "موقعیت متن روی صفحه پیدا نشد" else "Could not locate the text on the page") +
                    (engine.lastError?.let { " ($it)" } ?: ""),
            )
        }
        // A passage that lies inside a longer chosen passage is not drawn twice.
        val items = kept
            .filter { a -> kept.none { b -> b !== a && b.second.length > a.second.length && b.second.contains(a.second) } }
            .sortedBy { it.first }
            .map { it.third }

        val result = SmartPage(page, hash, System.currentTimeMillis(), items)
        mutex.withLock {
            val pages = readLocked(uri)
            pages[page] = result
            writeLocked(uri, pages)
        }
        return Result.Done(result, fromCache = false)
    }

    private suspend fun readLocked(uri: String): MutableMap<Int, SmartPage> = withContext(Dispatchers.IO) {
        val out = LinkedHashMap<Int, SmartPage>()
        try {
            val f = fileFor(uri)
            if (!f.exists()) return@withContext out
            val arr = JSONObject(f.readText(Charsets.UTF_8)).getJSONArray("pages")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val its = o.getJSONArray("items")
                val items = ArrayList<SmartHl>(its.length())
                for (k in 0 until its.length()) {
                    val it = its.getJSONObject(k)
                    val rs = it.getJSONArray("rects")
                    val rects = ArrayList<NRect>(rs.length())
                    for (q in 0 until rs.length()) {
                        val r = rs.getJSONArray(q)
                        rects += NRect(r.getDouble(0).toFloat(), r.getDouble(1).toFloat(), r.getDouble(2).toFloat(), r.getDouble(3).toFloat())
                    }
                    items += SmartHl(it.getString("text"), it.getInt("score"), rects)
                }
                val page = o.getInt("page")
                out[page] = SmartPage(page, o.getString("hash"), o.optLong("created"), items)
            }
        } catch (e: Exception) {
            // A damaged file must never stop the document from opening; it is simply treated as empty.
        }
        out
    }

    private suspend fun writeLocked(uri: String, pages: Map<Int, SmartPage>) = withContext(Dispatchers.IO) {
        try {
            val arr = JSONArray()
            for (p in pages.values.sortedBy { it.page }) {
                val its = JSONArray()
                for (h in p.items) {
                    val rs = JSONArray()
                    for (r in h.rects) rs.put(JSONArray().put(r.l.toDouble()).put(r.t.toDouble()).put(r.r.toDouble()).put(r.b.toDouble()))
                    its.put(JSONObject().put("text", h.text).put("score", h.score).put("rects", rs))
                }
                arr.put(JSONObject().put("page", p.page).put("hash", p.hash).put("created", p.created).put("items", its))
            }
            val f = fileFor(uri)
            val tmp = File(dir, f.name + ".tmp")
            tmp.writeText(JSONObject().put("v", 1).put("pages", arr).toString(), Charsets.UTF_8)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        } catch (e: Exception) {
            // saving is best effort; the result of this analysis is still shown
        }
    }

    companion object {
        /** A whole page is sent in ONE request (one page of a book is a few thousand characters). */
        const val MAX_PAGE_CHARS = 30_000
        const val MAX_PASSAGES = 40
        const val MIN_NORM_LENGTH = 12
    }
}
