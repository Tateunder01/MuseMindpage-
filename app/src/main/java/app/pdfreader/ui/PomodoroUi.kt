package app.pdfreader.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pdfreader.ui.l10n.localize
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private val Tomato = Color(0xFFE94B43)
private val Coffee = Color(0xFFC98A5B)
private val Night = Color(0xFF7C83D6)

@Composable
fun PomodoroSettingsCard(manager: PomodoroManager, isFa: Boolean) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var mode by rememberSaveable { mutableStateOf(manager.phase) }
    LaunchedEffect(manager.phase) { mode = manager.phase }
    fun num(n: Int) = if (isFa) n.localize("fa") else n.toString()
    val accent = when (mode) { "short" -> Coffee; "long" -> Night; else -> Tomato }

    Card(
        modifier = Modifier.fillMaxWidth().animateContentSize(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(24.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "🍅  " + if (isFa) "پومودورو" else "Pomodoro",
                    Modifier.weight(1f).clickable { expanded = !expanded }.padding(vertical = 8.dp),
                    fontWeight = FontWeight.Bold,
                )
                Switch(checked = manager.enabled, onCheckedChange = manager::updateEnabled)
            }
            if (!expanded || !manager.enabled) return@Column

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((id, fa, en) in listOf(Triple("focus", "تمرکز", "Focus"), Triple("short", "استراحت کوتاه", "Short"), Triple("long", "استراحت بلند", "Long"))) {
                    FilterChip(selected = mode == id, onClick = { mode = id; manager.choose(id) }, label = { Text(if (isFa) fa else en) })
                }
            }

            val minutes = when (mode) { "short" -> manager.shortMinutes; "long" -> manager.longMinutes; else -> manager.focusMinutes }
            TimeDial(minutes, accent, onChange = {
                when (mode) {
                    "short" -> manager.setDurations(s = it)
                    "long" -> manager.setDurations(l = it)
                    else -> manager.setDurations(f = it)
                }
            }) {
                val left = manager.remainingMs / 1000
                Text(
                    if (manager.running && mode == manager.phase) "${num((left / 60).toInt())}:${num((left % 60).toInt()).padStart(2, if (isFa) '۰' else '0')}" else num(minutes),
                    fontSize = 42.sp,
                    fontWeight = FontWeight.Black,
                )
                Canvas(Modifier.size(46.dp)) { modeIcon(mode, accent) }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { if (manager.running) manager.pause() else manager.start() },
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White),
                ) { Text(if (manager.running) (if (isFa) "توقف" else "Pause") else (if (isFa) "شروع" else "Start")) }
                OutlinedButton(onClick = manager::reset) { Text(if (isFa) "از اول" else "Reset") }
            }

            SessionDial(manager.longEvery, num(manager.longEvery), if (isFa) "جلسه" else "sessions") { manager.setDurations(every = it) }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (isFa) "ویبره" else "Haptics", Modifier.weight(1f))
                Switch(checked = manager.haptics, onCheckedChange = manager::updateHaptics)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (isFa) "گوجه خودکار هنگام باز کردن PDF" else "Show the tomato when a PDF opens", Modifier.weight(1f))
                Switch(checked = manager.promptOnPdfOpen, onCheckedChange = manager::updatePromptOnPdfOpen)
            }
        }
    }
}

/** A clock face of twelve five-minute slices; drag the hand around it to set 5 to 60 minutes. */
@Composable
private fun TimeDial(minutes: Int, accent: Color, onChange: (Int) -> Unit, face: @Composable ColumnScope.() -> Unit) {
    val set by rememberUpdatedState(onChange)
    val steps = (minutes / 5f).roundToInt().coerceIn(1, 12)
    val current by rememberUpdatedState(steps)
    val shown by animateFloatAsState(steps.toFloat(), label = "dial")
    val idle = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    val knob = MaterialTheme.colorScheme.surface
    Box(Modifier.size(240.dp), contentAlignment = Alignment.Center) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val mid = Offset(size.width / 2f, size.height / 2f)
                    // The middle is left to the page, so it can still be scrolled.
                    if (hypot(down.position.x - mid.x, down.position.y - mid.y) < size.width * 0.28f) return@awaitEachGesture
                    var last = current
                    var first = true
                    var change = down
                    while (change.pressed) {
                        val p = change.position - mid
                        val turn = (Math.toDegrees(atan2(p.x, -p.y).toDouble()) + 360) % 360
                        var k = (turn / 30).roundToInt().let { if (it == 0) 12 else it }
                        // While dragging, the hand stops at the top instead of jumping between 5 and 60.
                        if (!first && last >= 9 && k <= 3) k = 12
                        if (!first && last <= 3 && k >= 9) k = 1
                        if (k != last || first) set(k * 5)
                        last = k
                        first = false
                        change.consume()
                        change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    }
                }
            },
        ) {
            val w = 22.dp.toPx()
            val r = size.width / 2 - w
            val box = Size(r * 2, r * 2)
            val corner = Offset(center.x - r, center.y - r)
            drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = 0.22f), Color.Transparent)), radius = size.width / 2)
            for (i in 0 until 12) {
                drawArc(if (i < steps) accent else idle, -90f + i * 30f + 2f, 26f, false, corner, box, style = Stroke(w))
            }
            val a = Math.toRadians(shown * 30.0 - 90)
            val tip = Offset(center.x + r * cos(a).toFloat(), center.y + r * sin(a).toFloat())
            val from = Offset(center.x + r * 0.68f * cos(a).toFloat(), center.y + r * 0.68f * sin(a).toFloat())
            drawLine(accent, from, tip, 5.dp.toPx(), StrokeCap.Round)
            drawCircle(accent, 16.dp.toPx(), tip)
            drawCircle(knob, 8.dp.toPx(), tip)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, content = face)
    }
}

/** Focus sessions before the long break (1 to 4), each a quarter of the ring with its own small tomato. */
@Composable
private fun SessionDial(count: Int, label: String, unit: String, onChange: (Int) -> Unit) {
    val idle = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    Box(Modifier.size(170.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.width / 2 - 14.dp.toPx()
            val corner = Offset(center.x - r, center.y - r)
            for (i in 0 until 4) {
                drawArc(if (i < count) Tomato else idle, -86f + i * 90f, 82f, false, corner, Size(r * 2, r * 2), style = Stroke(8.dp.toPx(), cap = StrokeCap.Round))
                val a = Math.toRadians(i * 90.0 - 45)
                val at = Offset(center.x + r * cos(a).toFloat(), center.y + r * sin(a).toFloat())
                drawCircle(if (i < count) Tomato else Color.Gray, 10.dp.toPx(), at)
                drawCircle(Color(0xFF4F8D50), 4.dp.toPx(), at - Offset(0f, 9.dp.toPx()))
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { onChange(count - 1) }, enabled = count > 1, modifier = Modifier.width(42.dp), contentPadding = PaddingValues(0.dp)) { Text("−", fontSize = 26.sp) }
                Text(label, fontSize = 30.sp, fontWeight = FontWeight.Black)
                TextButton(onClick = { onChange(count + 1) }, enabled = count < 4, modifier = Modifier.width(42.dp), contentPadding = PaddingValues(0.dp)) { Text("+", fontSize = 26.sp) }
            }
            Text(unit, style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** A target for focus, a steaming cup for the short break, a bed for the long one. */
private fun DrawScope.modeIcon(mode: String, color: Color) {
    val u = size.width / 24f
    fun at(x: Float, y: Float) = Offset(x * u, y * u)
    val line = Stroke(1.8f * u, cap = StrokeCap.Round)
    fun stroke(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(color, at(x1, y1), at(x2, y2), 1.8f * u, StrokeCap.Round)
    when (mode) {
        "short" -> {
            drawPath(Path().apply { moveTo(4 * u, 10 * u); lineTo(17 * u, 10 * u); lineTo(15.5f * u, 19 * u); lineTo(5.5f * u, 19 * u); close() }, color)
            drawArc(color, -90f, 180f, false, at(14f, 11f), Size(7 * u, 6 * u), style = line)
            stroke(3f, 21.5f, 18f, 21.5f)
            for (x in listOf(7f, 10.5f, 14f)) {
                drawPath(Path().apply { moveTo(x * u, 7.5f * u); quadraticTo((x + 2) * u, 5.5f * u, x * u, 3 * u) }, color.copy(alpha = 0.7f), style = line)
            }
        }
        "long" -> {
            stroke(3f, 5f, 3f, 20f)
            stroke(21f, 12f, 21f, 20f)
            drawRect(color, at(3f, 13f), Size(18 * u, 4 * u))
            drawCircle(color, 2.2f * u, at(7f, 10.5f))
            drawRect(color.copy(alpha = 0.65f), at(10f, 9f), Size(11 * u, 4 * u))
        }
        else -> {
            drawCircle(color, 9 * u, at(11f, 13f), style = line)
            drawCircle(color, 5 * u, at(11f, 13f), style = line)
            drawCircle(color, 1.8f * u, at(11f, 13f))
            stroke(11f, 13f, 21f, 3f)
            stroke(21f, 3f, 17.5f, 3.5f)
            stroke(21f, 3f, 20.5f, 6.5f)
        }
    }
}
