package app.pdfreader.data

import android.content.Context
import android.content.SharedPreferences

/**
 * Cached AI results (OCR text, translations, handout parts, study sheets) are stored under hashed keys that cannot be
 * traced back to a book. Removing a book therefore bumps a small per-book counter that is mixed into those keys:
 * the old entries become unreachable (and are pruned later by the normal cache housekeeping), so a book that is
 * opened again starts completely clean. A book that was never removed keeps its original keys (tag is empty).
 */
object DocPurge {
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs == null) prefs = context.applicationContext.getSharedPreferences("doc_purge", Context.MODE_PRIVATE)
    }

    fun tag(uri: String): String {
        val n = prefs?.getInt(uri, 0) ?: 0
        return if (n == 0) "" else "#purge$n"
    }

    fun bump(uri: String) {
        val p = prefs ?: return
        p.edit().putInt(uri, p.getInt(uri, 0) + 1).apply()
    }
}
