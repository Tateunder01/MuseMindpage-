package app.pdfreader.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow

/** Book titles as shown to the reader: underscores become spaces. */
fun String.bookTitle(): String = replace('_', ' ').replace(Regex(" {2,}"), " ").trim()

/** A book title on the side its own language starts from: right for Persian or Arabic, left otherwise. */
@Composable
fun BookName(name: String, style: TextStyle, maxLines: Int = 2) {
    val title = name.bookTitle()
    val first = title.firstOrNull { it.isLetter() }?.let { Character.getDirectionality(it) }
    val rtl = first == Character.DIRECTIONALITY_RIGHT_TO_LEFT || first == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
    Text(
        title,
        modifier = Modifier.fillMaxWidth(),
        style = style.copy(textDirection = if (rtl) TextDirection.Rtl else TextDirection.Ltr),
        textAlign = if (rtl) TextAlign.Right else TextAlign.Left,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}
