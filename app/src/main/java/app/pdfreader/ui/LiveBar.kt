package app.pdfreader.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pdfreader.ui.l10n.LocalStrings
import kotlin.math.PI
import kotlin.math.sin

/**
 * The live voice bar at the bottom of the reader: the answer's text above (optional), and a curved bar with the
 * moving wave, the text on/off switch, the microphone switch and the close button. Colours follow the app theme.
 */
@Composable
fun LiveBar(live: LiveViewModel, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val ui by live.ui.collectAsStateWithLifecycle()
    val level by live.level.collectAsStateWithLifecycle()
    val fa = LocalStrings.current.isFa
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AnimatedVisibility(
            visible = ui.showText && (ui.modelText.isNotBlank() || ui.userText.isNotBlank() || ui.phase == LivePhase.ERROR),
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = scheme.surface.copy(alpha = 0.96f),
                tonalElevation = 6.dp,
                shadowElevation = 6.dp,
                modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth().border(1.dp, scheme.outlineVariant, RoundedCornerShape(20.dp)),
            ) {
                val scroll = rememberScrollState()
                LaunchedEffect(ui.modelText, ui.userText) { scroll.animateScrollTo(scroll.maxValue) }
                Column(
                    Modifier.heightIn(max = 170.dp).verticalScroll(scroll).padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (ui.phase == LivePhase.ERROR) {
                        Text(ui.error, color = scheme.error, style = MaterialTheme.typography.bodySmall)
                    } else {
                        if (ui.userText.isNotBlank()) {
                            Text(ui.userText, color = scheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                        }
                        if (ui.modelText.isNotBlank()) {
                            Text(ui.modelText, color = scheme.onSurface, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
        // A tiny note once the session is connected.
        AnimatedVisibility(visible = ui.hint, enter = fadeIn(), exit = fadeOut()) {
            Surface(shape = RoundedCornerShape(50), color = scheme.inverseSurface.copy(alpha = 0.9f)) {
                Text(
                    if (fa) "اکنون صحبت کنید" else "Speak now",
                    color = scheme.inverseOnSurface,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
        // A small pill that only wraps its content: a short wave and three buttons. Always left to right.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = scheme.surface,
                shadowElevation = 8.dp,
                tonalElevation = 2.dp,
                modifier = Modifier.border(1.dp, scheme.outlineVariant, RoundedCornerShape(26.dp)),
            ) {
                Row(
                    Modifier.height(46.dp).padding(start = 14.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(46.dp).height(46.dp), contentAlignment = Alignment.Center) {
                        LiveWave(
                            level = if (ui.phase == LivePhase.LISTENING || ui.phase == LivePhase.SPEAKING) level else 0f,
                            speaking = ui.phase == LivePhase.SPEAKING,
                        )
                    }
                    // Show / hide the text of the answer: a keyboard, struck through when the text is hidden.
                    IconButton(onClick = { live.toggleText() }, modifier = Modifier.size(38.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Filled.Keyboard, if (fa) "نمایش متن" else "Show text",
                                modifier = Modifier.size(20.dp),
                                tint = if (ui.showText) scheme.primary else scheme.onSurfaceVariant,
                            )
                            if (!ui.showText) {
                                val c = scheme.onSurfaceVariant
                                Canvas(Modifier.size(20.dp)) {
                                    drawLine(
                                        c, Offset(size.width * 0.12f, size.height * 0.88f), Offset(size.width * 0.88f, size.height * 0.12f),
                                        strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round,
                                    )
                                }
                            }
                        }
                    }
                    IconButton(onClick = { live.toggleMic() }, enabled = ui.phase != LivePhase.ERROR, modifier = Modifier.size(38.dp)) {
                        Icon(
                            if (ui.micOn) Icons.Filled.Mic else Icons.Filled.MicOff,
                            if (fa) "میکروفون" else "Microphone",
                            modifier = Modifier.size(20.dp),
                            tint = if (ui.micOn) scheme.primary else scheme.error,
                        )
                    }
                    IconButton(onClick = onClose, modifier = Modifier.size(38.dp)) {
                        Icon(Icons.Filled.Close, if (fa) "پایان لایو" else "End live", modifier = Modifier.size(20.dp), tint = scheme.onSurface)
                    }
                }
            }
        }
    }
}

/** A few soft sine waves: calm when idle, higher with the voice. */
@Composable
private fun LiveWave(level: Float, speaking: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val t = rememberInfiniteTransition(label = "wave")
    val phase by t.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart), label = "p")
    var smooth by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(level) { smooth = smooth + (level.coerceIn(0f, 1f) * 4f - smooth) * 0.6f }
    val amp = (0.08f + smooth.coerceIn(0f, 1f) * 0.9f)
    val main = if (speaking) scheme.primary else scheme.tertiary
    Canvas(Modifier.width(40.dp).height(26.dp)) {
        val w = size.width
        val mid = size.height / 2f
        fun wave(scale: Float, speed: Float, freq: Float, alpha: Float, width: Float) {
            val path = Path()
            val n = 60
            for (i in 0..n) {
                val x = w * i / n
                val edge = sin(PI.toFloat() * i / n) // calm at both ends
                val y = mid + sin(i * freq + phase * speed) * mid * 0.85f * amp * scale * edge
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, main.copy(alpha = alpha), style = Stroke(width = width.dp.toPx(), cap = StrokeCap.Round))
        }
        wave(1f, 1f, 0.28f, 0.95f, 3.2f)
        wave(0.7f, -1.4f, 0.37f, 0.55f, 2.4f)
        wave(0.45f, 2f, 0.5f, 0.3f, 1.8f)
    }
}
