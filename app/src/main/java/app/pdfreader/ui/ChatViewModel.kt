package app.pdfreader.ui

import app.pdfreader.ui.l10n.tr
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pdfreader.ReaderApp
import app.pdfreader.ai.AiRouter
import app.pdfreader.ai.Capability
import app.pdfreader.ai.PT
import app.pdfreader.ai.Prompts
import app.pdfreader.core.pdf.PdfDocument
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class ChatMsg(val fromUser: Boolean, val text: String, val page: Int, val pending: Boolean = false)

/** Chat about the page the user is looking at. The page text comes from the same cached extraction as translation. */
class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val container = (app as ReaderApp).container
    private val texts = container.pageText
    private val router = container.router
    private val settings = container.settings

    private val _messages = MutableStateFlow<List<ChatMsg>>(emptyList())
    val messages: StateFlow<List<ChatMsg>> = _messages.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private var job: Job? = null

    /** Text typed but not sent yet; it survives closing the chat sheet, like the conversation itself. */
    private val _draft = MutableStateFlow("")
    val draft: StateFlow<String> = _draft.asStateFlow()
    fun setDraft(text: String) { _draft.value = text }
    private var lastActivityMs = System.currentTimeMillis()
    private var boundDoc: String? = null

    /**
     * Called when the chat is opened. The conversation survives closing the sheet; it is dropped only when
     * another document is opened or when nothing happened for [maxIdleMs] (default 30 minutes).
     */
    fun openFor(docUri: String, maxIdleMs: Long = 30 * 60_000L) {
        val now = System.currentTimeMillis()
        val otherDoc = boundDoc != null && boundDoc != docUri
        val stale = !_busy.value && _messages.value.isNotEmpty() && now - lastActivityMs > maxIdleMs
        if (otherDoc || stale) clear()
        boundDoc = docUri
    }

    private fun replaceLast(text: String, pending: Boolean) {
        val list = _messages.value
        if (list.isEmpty()) return
        val last = list.last()
        _messages.value = list.dropLast(1) + ChatMsg(false, text, last.page, pending)
    }

    private fun selectRelevantContext(text: String, question: String, maxChars: Int = 20000): String {
        if (text.length <= maxChars) return text
        val paragraphs = text.split(Regex("\n{2,}"))
        if (paragraphs.size <= 1) return text.take(maxChars)

        val keywords = question.lowercase()
            .split(Regex("[\\s.,;:!؟?()\\-\"']+"))
            .filter { it.length >= 3 }
            .toSet()

        val scored = paragraphs.mapIndexed { idx, p ->
            val pLower = p.lowercase()
            val score = keywords.count { kw -> pLower.contains(kw) } + (if (idx == 0) 1 else 0)
            Triple(idx, p, score)
        }

        val selected = mutableListOf<Pair<Int, String>>()
        var curLen = 0
        val first = scored.first()
        selected.add(first.first to first.second)
        curLen += first.second.length + 2

        val sortedByScore = scored.drop(1).sortedByDescending { it.third }
        for (item in sortedByScore) {
            if (curLen + item.second.length + 2 <= maxChars) {
                selected.add(item.first to item.second)
                curLen += item.second.length + 2
            }
        }
        return selected.sortedBy { it.first }.joinToString("\n\n") { it.second }
    }

    fun send(doc: PdfDocument, docUri: String, fromPage: Int, toPage: Int, question: String) {
        val q = question.trim()
        if (q.isEmpty() || _busy.value) return
        val minP = minOf(fromPage, toPage).coerceIn(0, doc.pageCount - 1)
        val maxP = maxOf(fromPage, toPage).coerceIn(0, doc.pageCount - 1)
        val isRange = minP != maxP
        val label = if (isRange) tr("صفحات ${minP + 1} تا ${maxP + 1}", "pages ${minP + 1} to ${maxP + 1}") else tr("صفحه ${minP + 1}", "page ${minP + 1}")

        // Last 3 turns (max 6 messages: user + assistant), assistant replies capped to 500 chars
        val history = _messages.value.filter { !it.pending }.takeLast(6)
            .joinToString("\n") { (if (it.fromUser) "User: " else "Assistant: ") + it.text.take(500) }
        _messages.value = _messages.value + ChatMsg(true, q, minP) + ChatMsg(false, "", minP, pending = true)
        _busy.value = true
        lastActivityMs = System.currentTimeMillis()
        job = viewModelScope.launch {
            try {
                val s = settings.state.value
                replaceLast(tr("در حال خواندن $label…", "Reading $label…"), true)
                val rawText = if (!isRange) {
                    when (val ex = texts.extract(doc, docUri, minP, s)) {
                        is PT.Ok -> ex.text
                        PT.NoText -> ""
                        is PT.Fail -> {
                            replaceLast("⚠ " + ex.message, false)
                            return@launch
                        }
                    }
                } else {
                    val sb = StringBuilder()
                    for (p in minP..maxP) {
                        when (val ex = texts.extract(doc, docUri, p, s)) {
                            is PT.Ok -> sb.append(tr("[صفحه ${p + 1}]\n${ex.text}\n\n", "Page ${p + 1}"))
                            else -> {}
                        }
                    }
                    sb.toString()
                }
                val pageText = selectRelevantContext(rawText, q, 7500)
                replaceLast("…", true)
                val req = if (!isRange) {
                    Prompts.buildChat(s, minP, pageText, history, q)
                } else {
                    val prompt = "You are an expert study assistant for this textbook. The user is studying pages ${minP + 1} to ${maxP + 1}.\n" +
                        "Relevant excerpts from these pages:\n$pageText\n\n" +
                        (if (history.isNotBlank()) "Chat history:\n$history\n\n" else "") +
                        "Question: $q\n" +
                        "Provide a thorough, educational, and well-structured answer in the language of the question (or Persian)."
                    app.pdfreader.ai.AiRequest(prompt = prompt, task = app.pdfreader.ai.AiTask.EXPLAIN)
                }
                when (val o = router.run(Capability.TEXT, req, s.preferredModel) { partial -> replaceLast(partial, true) }) {
                    is AiRouter.Outcome.Ok -> replaceLast(o.text, false)
                    is AiRouter.Outcome.Failed -> replaceLast("⚠ " + texts.describe(o), false)
                }
            } finally {
                _busy.value = false
                lastActivityMs = System.currentTimeMillis()
            }
        }
    }

    fun send(doc: PdfDocument, docUri: String, page: Int, question: String) =
        send(doc, docUri, page, page, question)

    fun clear() {
        job?.cancel()
        _busy.value = false
        _messages.value = emptyList()
        _draft.value = ""
    }
}
