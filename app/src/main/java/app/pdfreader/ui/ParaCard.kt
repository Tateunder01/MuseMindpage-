package app.pdfreader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pdfreader.ui.l10n.LocalStrings
import kotlin.math.roundToInt

/** The translation shown like a subtitle next to a tapped paragraph of a PDF page. */
class ParaCard(
    val page: Int,
    /** Top and bottom edge of the paragraph, as fractions of the page height. */
    val top: Float,
    val bottom: Float,
    val text: String?,
    val error: String?,
    val rtl: Boolean,
    val loading: Boolean,
)

/**
 * The card goes right under the paragraph; when there is not enough room left on the page (the next page would
 * cover it) it goes right above the paragraph instead, so it is always fully visible.
 */
@Composable
fun ParaCardOverlay(card: ParaCard, onDismiss: () -> Unit) {
    val isFa = LocalStrings.current.isFa
    // The card is placed inside the page: under the paragraph when there is room, otherwise above it, otherwise at
    // the bottom of the page. (Under the page edge it would disappear behind the next page.)
    Layout(
        modifier = Modifier.fillMaxSize(),
        content = {
            CompositionLocalProvider(
                LocalLayoutDirection provides if (card.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
            ) {
                Surface(
                    modifier = Modifier
                        .padding(horizontal = 8.dp)
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .clickable(onClick = onDismiss),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    tonalElevation = 4.dp,
                    shadowElevation = 8.dp,
                ) {
                    Column(
                        Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        when {
                            card.loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(if (isFa) "در حال ترجمه…" else "Translating…", fontSize = 13.sp)
                            }
                            card.text != null -> Text(card.text, fontSize = 14.sp, lineHeight = 21.sp)
                            else -> Text(
                                card.error ?: (if (isFa) "ترجمه انجام نشد" else "Translation failed"),
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
        },
    ) { measurables, constraints ->
        val placeable = measurables.first().measure(constraints.copy(minWidth = 0, minHeight = 0))
        val pageH = constraints.maxHeight
        val gap = 3.dp.roundToPx()
        val topPx = (card.top * pageH).roundToInt()
        val bottomPx = (card.bottom * pageH).roundToInt()
        val y = when {
            bottomPx + gap + placeable.height <= pageH -> bottomPx + gap
            topPx - gap - placeable.height >= 0 -> topPx - gap - placeable.height
            else -> (pageH - placeable.height).coerceAtLeast(0)
        }
        layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(0, y) }
    }
}
