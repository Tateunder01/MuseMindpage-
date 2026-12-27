package app.pdfreader.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pdfreader.R
import app.pdfreader.ReaderApp
import app.pdfreader.core.pdf.PdfDocument
import app.pdfreader.core.pdf.PdfError
import app.pdfreader.core.pdf.PdfOpenResult
import app.pdfreader.data.DocumentEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface ReaderState {
    data object Closed : ReaderState
    data object Loading : ReaderState
    data class Error(@StringRes val message: Int) : ReaderState
    class Open(
        val uri: String,
        val name: String,
        val doc: PdfDocument,
        val aspects: List<Float>,
        // Mutable on purpose: the reader screen is rebuilt after Settings/Usage and must resume at the CURRENT spot,
        // not at the page where the book was first opened. Updated from saveProgress; not observed by Compose.
        var startPage: Int,
        var startOffset: Int,
    ) : ReaderState
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val container = (app as ReaderApp).container
    private val dao = container.db.documentDao()

    val documents: StateFlow<List<DocumentEntity>> =
        dao.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _reader = MutableStateFlow<ReaderState>(ReaderState.Closed)
    val reader: StateFlow<ReaderState> = _reader.asStateFlow()

    private var openJob: Job? = null

    fun openDocument(uri: Uri) {
        openJob?.cancel()
        closeCurrentDoc()
        _reader.value = ReaderState.Loading
        openJob = viewModelScope.launch {
            when (val result = container.engine.open(uri)) {
                is PdfOpenResult.Error -> _reader.value = ReaderState.Error(
                    when (result.kind) {
                        PdfError.ENCRYPTED -> R.string.err_encrypted
                        PdfError.CORRUPT -> R.string.err_corrupt
                        PdfError.UNREADABLE -> R.string.err_unreadable
                    }
                )
                is PdfOpenResult.Ok -> {
                    val doc = result.doc
                    try {
                        val key = uri.toString()
                        val old = dao.get(key)
                        val isHandoutFile = key.contains("/handouts/") || key.contains("files/handouts")
                        // A generated handout / translation is named after its book and page range, not after its file name.
                        val handoutTitle = if (isHandoutFile) {
                            try {
                                val fileName = key.substringAfterLast('/').substringBefore('?')
                                container.handoutDao.findByFileName(Uri.decode(fileName))?.title?.takeIf { it.isNotBlank() }
                            } catch (_: Exception) { null }
                        } else null
                        val name = handoutTitle ?: old?.name ?: displayName(uri)
                        val aspects = loadAspects(doc)
                        val isHandout = key.contains("/handouts/") || key.contains("files/handouts")
                        // A handout / translation is not a row of the library, so its place is kept on the side:
                        // closing and re-opening it continues where the person stopped.
                        val saved = if (isHandout) handoutPlace(key) else null
                        val page = (old?.lastPage ?: saved?.first ?: 0).coerceIn(0, doc.pageCount - 1)
                        val offset = old?.lastOffset ?: saved?.second ?: 0
                        if (!isHandout) {
                            dao.upsert(
                                DocumentEntity(
                                    uri = key, name = name, pageCount = doc.pageCount,
                                    lastPage = page, lastOffset = offset,
                                    favorite = old?.favorite ?: false,
                                    lastOpened = System.currentTimeMillis(),
                                )
                            )
                        }
                        _reader.value = ReaderState.Open(key, name, doc, aspects, page, offset)
                        if (!isHandout) {
                            viewModelScope.launch { app.pdfreader.data.Thumbnails.ensure(getApplication<Application>(), key, doc) }
                        }
                    } catch (e: CancellationException) {
                        doc.close()
                        throw e
                    } catch (e: Exception) {
                        doc.close()
                        _reader.value = ReaderState.Error(R.string.err_corrupt)
                    }
                }
            }
        }
    }

    private suspend fun loadAspects(doc: PdfDocument): List<Float> {
        val first = doc.pageAspect(0)
        return List(doc.pageCount) { first }
    }

    private fun displayName(uri: Uri): String {
        val fromProvider = try {
            getApplication<Application>().contentResolver
                .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (e: Exception) {
            null
        }
        val raw = fromProvider ?: uri.lastPathSegment ?: "PDF"
        return raw.removeSuffix(".pdf").removeSuffix(".PDF")
    }

    fun saveProgress(uri: String, page: Int, offset: Int) {
        (_reader.value as? ReaderState.Open)?.takeIf { it.uri == uri }?.let {
            it.startPage = page
            it.startOffset = offset
        }
        if (uri.contains("/handouts/") || uri.contains("files/handouts")) {
            try {
                handoutPrefs.edit().putString(uri, "$page:$offset").apply()
            } catch (_: Exception) { }
            return
        }
        viewModelScope.launch { dao.updateProgress(uri, page, offset) }
    }

    private val handoutPrefs
        get() = getApplication<Application>().getSharedPreferences("mindpage_handout_place", android.content.Context.MODE_PRIVATE)

    /** The page and scroll offset where a generated handout / translation was left, or null when it was never read. */
    private fun handoutPlace(key: String): Pair<Int, Int>? = try {
        handoutPrefs.getString(key, null)?.split(':')?.let { (it[0].toInt()) to (it[1].toInt()) }
    } catch (_: Exception) { null }

    /** Puts the bundled first-run sample into Recent without opening it. */
    fun seedSample(uri: Uri, name: String) {
        viewModelScope.launch {
            if (dao.get(uri.toString()) == null) {
                dao.upsert(DocumentEntity(uri.toString(), name, 2, 0, 0, false, System.currentTimeMillis()))
            }
        }
    }

    fun toggleFavorite(doc: DocumentEntity) {
        viewModelScope.launch { dao.setFavorite(doc.uri, !doc.favorite) }
    }

    /**
     * Removes a book completely: its handouts and translations (rows, PDFs and figure crops), highlights and notes,
     * smart highlights, audio clips, cached OCR/translation/study results, thumbnail and the imported copy.
     * The person's original PDF file is never touched.
     */
    fun removeFromList(doc: DocumentEntity) {
        viewModelScope.launch {
            val appCtx = getApplication<Application>()
            withContext(Dispatchers.IO) {
                try {
                    for (h in container.handoutDao.listForDoc(doc.uri)) {
                        try {
                            File(h.pdfPath).delete()
                            File(h.pdfPath + app.pdfreader.data.MarkdownPdf.SPEECH_SIDECAR_SUFFIX).delete()
                            Regex("(?m)^\\[\\[img:([^|\\n]+)\\|").findAll(h.markdown).forEach { m -> try { File(m.groupValues[1]).delete() } catch (_: Exception) {} }
                        } catch (_: Exception) {}
                    }
                    container.handoutDao.deleteForDoc(doc.uri)
                } catch (_: Exception) {}
                try { container.annotations.delete(doc.uri) } catch (_: Exception) {}
                try { container.smartHighlight.clear(doc.uri) } catch (_: Exception) {}
                try { container.readAloud.deleteAudioForDoc(doc.uri) } catch (_: Exception) {}
                try { app.pdfreader.data.DocPurge.bump(doc.uri) } catch (_: Exception) {}
                try {
                    // A private copy made at import time is removed too (the original file stays where it is).
                    val path = Uri.parse(doc.uri).takeIf { it.scheme == "file" }?.path
                    val imported = File(appCtx.filesDir, "imported")
                    if (path != null && path.startsWith(imported.path)) {
                        val f = File(path)
                        f.delete()
                        f.parentFile?.let { p -> if (p != imported && p.listFiles().isNullOrEmpty()) p.delete() }
                    }
                } catch (_: Exception) {}
                dao.delete(doc.uri)
                app.pdfreader.data.Thumbnails.delete(appCtx, doc.uri)
            }
        }
    }

    fun closeReader() {
        openJob?.cancel()
        closeCurrentDoc()
        _reader.value = ReaderState.Closed
    }

    private fun closeCurrentDoc() {
        (_reader.value as? ReaderState.Open)?.doc?.close()
    }

    override fun onCleared() {
        closeCurrentDoc()
        super.onCleared()
    }

    private companion object {
        const val MAX_EXACT_PAGES = 1500
    }
}
