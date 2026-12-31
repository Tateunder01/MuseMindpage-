package app.pdfreader.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp

/** Choices of the text selection toolbar, kept between runs. */
object SelectionPrefs {
    private fun prefs(c: Context) = c.getSharedPreferences("selection_tools", 0)
    fun color(c: Context, fallback: Int) = prefs(c).getInt("color", fallback)
    fun setColor(c: Context, v: Int) = prefs(c).edit().putInt("color", v).apply()

    /** "google" (Google Translate) or "colordict" (ColorDict). */
    fun dictionary(c: Context) = prefs(c).getString("dictionary", "google") ?: "google"
    fun setDictionary(c: Context, v: String) = prefs(c).edit().putString("dictionary", v).apply()
}

private const val TRANSLATE = "com.google.android.apps.translate"
private const val COLORDICT = "com.socialnmobile.colordict"
private const val ANKI = "com.ichi2.anki"

private fun tryStart(c: Context, intent: Intent) = try {
    c.startActivity(intent)
    true
} catch (e: ActivityNotFoundException) {
    false
} catch (e: SecurityException) {
    false
}

private fun openStore(c: Context, pkg: String) {
    if (!tryStart(c, Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")))) {
        tryStart(c, Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg")))
    }
}

private fun processText(pkg: String, text: String) = Intent(Intent.ACTION_PROCESS_TEXT)
    .setType("text/plain")
    .setPackage(pkg)
    .putExtra(Intent.EXTRA_PROCESS_TEXT, text)
    .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)

/** Shows [text] in the chosen dictionary as a small window over the book; opens the store if it is missing. */
fun lookUp(c: Context, text: String) {
    if (SelectionPrefs.dictionary(c) == "colordict") {
        val search = Intent("colordict.intent.action.SEARCH").setPackage(COLORDICT)
            .putExtra("EXTRA_QUERY", text).putExtra("EXTRA_FULLSCREEN", false)
        if (!tryStart(c, search)) openStore(c, COLORDICT)
    } else if (!tryStart(c, processText(TRANSLATE, text))) {
        openStore(c, TRANSLATE)
    }
}

/** A new AnkiDroid card with [text] on its front. */
fun addToAnki(c: Context, text: String) {
    if (tryStart(c, processText(ANKI, text))) return
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(ANKI).putExtra(Intent.EXTRA_SUBJECT, text).putExtra(Intent.EXTRA_TEXT, "")
    if (!tryStart(c, send)) openStore(c, ANKI)
}

/** The icon of a marking style: 0 highlight, 1 underline, 2 wavy line under the letter. */
@Composable
fun StyleIcon(kind: Int, tint: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            "A",
            color = tint,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.labelLarge,
            textDecoration = if (kind == 1) TextDecoration.Underline else null,
        )
        if (kind == 2) {
            Canvas(Modifier.width(16.dp).height(4.dp)) {
                val step = size.width / 4
                for (i in 0 until 4) {
                    val y = if (i % 2 == 0) 0f else size.height
                    drawLine(tint, Offset(i * step, y), Offset((i + 1) * step, size.height - y), 1.5.dp.toPx())
                }
            }
        }
    }
}
