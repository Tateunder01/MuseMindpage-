package app.pdfreader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pdfreader.ui.l10n.LocalStrings
import kotlinx.coroutines.delay

/**
 * Background-job indicator for handout / range translation.
 *
 * - RUNNING: a tiny, non-intrusive chip (progress + short label) so the reader stays readable.
 * - DONE: a success card with an Open button (auto-closes after a few seconds).
 * - ERROR: an error card that stays until the user dismisses it.
 */
@Composable
fun BgJobBanner(
    bg: BgState?,
    onClose: () -> Unit,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (bg == null) return
    val fa = LocalStrings.current.isFa
    val isTr = bg.kind == "translation"

    when (bg.status) {
        BgStatus.RUNNING -> {
            val label = if (isTr) {
                if (fa) "در حال ترجمه…" else "Translating…"
            } else {
                if (fa) "در حال تولید جزوه…" else "Creating handout…"
            }
            Surface(
                modifier = modifier
                    .padding(horizontal = 16.dp)
                    .widthIn(max = 280.dp),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.92f),
                tonalElevation = 2.dp,
                shadowElevation = 2.dp,
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(
                        Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    IconButton(onClick = onClose, modifier = Modifier.size(22.dp)) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = if (fa) "لغو" else "Cancel",
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        BgStatus.DONE, BgStatus.ERROR -> {
            LaunchedEffect(bg) {
                if (bg.status == BgStatus.DONE) {
                    delay(12_000L)
                    onClose()
                }
            }
            val title = when (bg.status) {
                BgStatus.DONE -> if (isTr) (if (fa) "ترجمه آماده شد" else "Translation ready")
                    else (if (fa) "جزوه آماده شد" else "Handout ready")
                else -> if (isTr) (if (fa) "ترجمه انجام نشد" else "Translation failed")
                    else (if (fa) "تولید جزوه انجام نشد" else "Handout failed")
            }
            val container = if (bg.status == BgStatus.ERROR)
                MaterialTheme.colorScheme.errorContainer
            else MaterialTheme.colorScheme.primaryContainer

            Surface(
                modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp),
                shape = RoundedCornerShape(18.dp),
                color = container,
                tonalElevation = 6.dp,
                shadowElevation = 6.dp,
            ) {
                Row(
                    Modifier.padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (bg.status == BgStatus.DONE) {
                        Icon(Icons.Default.CheckCircle, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
                    } else {
                        Icon(Icons.Default.Error, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.error)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        Text(
                            bg.message,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = if (bg.status == BgStatus.ERROR) 6 else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (bg.status == BgStatus.DONE && bg.handoutId != null) {
                        TextButton(onClick = { onOpen(bg.handoutId) }) { Text(if (fa) "باز کردن" else "Open") }
                    }
                    IconButton(onClick = onClose) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = if (fa) "بستن" else "Close",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}
