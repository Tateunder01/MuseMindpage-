package app.pdfreader.ui

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import app.pdfreader.ui.l10n.LocalStrings
import app.pdfreader.ui.l10n.localize

class PomodoroManager(context: Context) {
    private val prefs = context.getSharedPreferences("mindpage_pomodoro", Context.MODE_PRIVATE)
    var enabled by mutableStateOf(prefs.getBoolean("enabled", true)); private set
    var haptics by mutableStateOf(prefs.getBoolean("haptics", true)); private set
    /** The floating tomato was closed with its cross; cleared on the next start or the next visit to a book. */
    var dismissed by mutableStateOf(false)
    var promptOnPdfOpen by mutableStateOf(prefs.getBoolean("prompt_on_pdf_open", false)); private set
    /** Saved position of the floating tomato as fractions (0..1) of the free area; -1 = never moved (default spot). */
    var posX by mutableFloatStateOf(prefs.getFloat("pos_x", -1f)); private set
    var posY by mutableFloatStateOf(prefs.getFloat("pos_y", -1f)); private set
    val hasPosition: Boolean get() = posX >= 0f && posY >= 0f
    var focusMinutes by mutableIntStateOf(prefs.getInt("focus", 25)); private set
    var shortMinutes by mutableIntStateOf(prefs.getInt("short", 5)); private set
    var longMinutes by mutableIntStateOf(prefs.getInt("long", 15)); private set
    var longEvery by mutableIntStateOf(prefs.getInt("every", 4).coerceIn(1, 4)); private set
    var phase by mutableStateOf(prefs.getString("phase", "focus") ?: "focus"); private set
    var round by mutableIntStateOf(prefs.getInt("round", 1)); private set
    var running by mutableStateOf(prefs.getBoolean("running", false)); private set
    var remainingMs by mutableLongStateOf(prefs.getLong("remaining", focusMinutes * 60_000L)); private set
    private var deadline by mutableLongStateOf(prefs.getLong("deadline", 0L))

    init {
        if (running && deadline > 0L) remainingMs = (deadline - System.currentTimeMillis()).coerceAtLeast(0L)
    }
    private fun save() { prefs.edit().putBoolean("enabled", enabled).putBoolean("haptics", haptics).putBoolean("prompt_on_pdf_open", promptOnPdfOpen).putFloat("pos_x", posX).putFloat("pos_y", posY).putInt("focus", focusMinutes).putInt("short", shortMinutes).putInt("long", longMinutes).putInt("every", longEvery).putString("phase", phase).putInt("round", round).putBoolean("running", running).putLong("remaining", remainingMs).putLong("deadline", deadline).apply() }
    fun updateEnabled(v: Boolean) { enabled = v; save() }
    fun updateHaptics(v: Boolean) { haptics = v; save() }
    fun updatePromptOnPdfOpen(v: Boolean) { promptOnPdfOpen = v; save() }
    fun updatePosition(fx: Float, fy: Float) { posX = fx.coerceIn(0f, 1f); posY = fy.coerceIn(0f, 1f); save() }
    /** Shows another mode on the stopped timer. */
    fun choose(p: String) { if (!running) { phase = p; remainingMs = durationForPhase(); save() } }
    fun setDurations(f: Int = focusMinutes, s: Int = shortMinutes, l: Int = longMinutes, every: Int = longEvery) { focusMinutes=f.coerceIn(1,180); shortMinutes=s.coerceIn(1,60); longMinutes=l.coerceIn(1,90); longEvery=every.coerceIn(1,4); if (!running) remainingMs = durationForPhase(); save() }
    private fun durationForPhase() = when(phase) { "short" -> shortMinutes * 60_000L; "long" -> longMinutes * 60_000L; else -> focusMinutes * 60_000L }
    fun start() { dismissed = false; if (!running) { if (remainingMs <= 0L) remainingMs=durationForPhase(); running=true; deadline=System.currentTimeMillis()+remainingMs; save() } }
    fun pause() { if (running) { remainingMs=(deadline-System.currentTimeMillis()).coerceAtLeast(0L); running=false; deadline=0L; save() } }
    fun tick() { if (running) { remainingMs=(deadline-System.currentTimeMillis()).coerceAtLeast(0L); if (remainingMs==0L) advance(); else save() } }
    fun skip() { advance() }
    fun reset() { running=false; phase="focus"; round=1; remainingMs=durationForPhase(); deadline=0L; save() }
    private fun advance() {
        val old = phase
        phase = when(old) { "focus" -> if (round >= longEvery) "long" else "short"; "short" -> "focus"; else -> "focus" }
        if (old == "short") round = (round + 1).coerceAtMost(longEvery)
        if (old == "long") round = 1
        remainingMs=durationForPhase(); running=true; deadline=System.currentTimeMillis()+remainingMs; save()
        if (haptics) vibrate(if (phase=="long") 520L else 100L)
    }
    private fun vibrate(duration: Long) {
        try {
            val ctx = appContext ?: return
            val vibrator: Vibrator = if (Build.VERSION.SDK_INT >= 31) {
                (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                (ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
            }
            if (Build.VERSION.SDK_INT >= 26) {
                vibrator.vibrate(VibrationEffect.createOneShot(duration, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(duration)
            }
        } catch (_: Exception) { }
    }
    companion object { @Volatile private var appContext: Context? = null; fun create(context: Context) = PomodoroManager(context.applicationContext).also { appContext=context.applicationContext } }
}

/** Keeps the countdown running on every screen, even when the tomato itself is not shown. */
@Composable
fun PomodoroTicker(manager: PomodoroManager) {
    LaunchedEffect(manager.running, manager.enabled) {
        while (manager.running && manager.enabled) { delay(1_000); manager.tick() }
    }
}

/**
 * The floating tomato. Shown only while the timer runs (the caller shows it only on the PDF page). It can be dragged
 * anywhere; the spot is saved as a fraction of the screen and restored until the user moves it again.
 */
@Composable
fun PomodoroFloatingWidget(manager: PomodoroManager) {
    DisposableEffect(Unit) { onDispose { manager.dismissed = false } }
    if (!manager.enabled || manager.dismissed || (!manager.running && !manager.promptOnPdfOpen)) return
    var faded by remember { mutableStateOf(false) }
    var interactionToken by remember { mutableIntStateOf(0) }
    LaunchedEffect(manager.running, manager.phase, interactionToken) {
        faded=false
        delay(5_000); faded=true
    }
    val alpha by animateFloatAsState(if(faded) 0.48f else 1f, label="pomodoroAlpha")
    val scale by animateFloatAsState(if(faded) 0.88f else 1f, label="pomodoroScale")
    val mins=(manager.remainingMs/60_000L).toInt()
    val secs=((manager.remainingMs%60_000L)/1000L).toInt()
    val time="%02d:%02d".format(mins,secs)
    val density = LocalDensity.current
    val sizePx = with(density) { 66.dp.toPx() }
    val marginPx = with(density) { 12.dp.toPx() }
    val defaultTopPx = with(density) { 112.dp.toPx() }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val maxX = (constraints.maxWidth - sizePx).coerceAtLeast(0f)
        val maxY = (constraints.maxHeight - sizePx).coerceAtLeast(0f)
        var x by remember(maxX, maxY, manager.posX, manager.posY) {
            mutableFloatStateOf(if (manager.hasPosition) manager.posX * maxX else (maxX - marginPx).coerceIn(0f, maxX))
        }
        var y by remember(maxX, maxY, manager.posX, manager.posY) {
            mutableFloatStateOf(if (manager.hasPosition) manager.posY * maxY else defaultTopPx.coerceIn(0f, maxY))
        }
        Box(
            Modifier
                .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                .size(66.dp)
                .scale(scale)
                .alpha(alpha)
                .clickable { faded=false; interactionToken++; if (!manager.running) manager.start() }
                .pointerInput(maxX, maxY) {
                    detectDragGestures(
                        onDragStart = { faded = false; interactionToken++ },
                        onDragEnd = {
                            manager.updatePosition(
                                if (maxX > 0f) x / maxX else 0f,
                                if (maxY > 0f) y / maxY else 0f,
                            )
                        },
                        onDragCancel = {
                            manager.updatePosition(
                                if (maxX > 0f) x / maxX else 0f,
                                if (maxY > 0f) y / maxY else 0f,
                            )
                        },
                    ) { change, drag ->
                        change.consume()
                        x = (x + drag.x).coerceIn(0f, maxX)
                        y = (y + drag.y).coerceIn(0f, maxY)
                    }
                },
            contentAlignment=Alignment.Center
        ) {
            val timePaint = remember {
                android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    textAlign = android.graphics.Paint.Align.CENTER
                    typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
                    color = android.graphics.Color.WHITE
                }
            }
            val onBreak = manager.phase != "focus"
            // Everything is drawn on one canvas so the texts can be centred by their real glyph bounds:
            // the time in the middle of the tomato body (the oval below), the round number in the middle of its badge.
            Canvas(Modifier.fillMaxSize()) {
                val c=if(manager.phase=="focus") Color(0xFFE94B43) else Color(0xFFE9A477)
                val ovalCy = size.height * 0.555f
                drawOval(c, topLeft=Offset(size.width*.13f,size.height*.19f), size=Size(size.width*.74f,size.height*.73f))
                val leaf=Path().apply { moveTo(size.width*.48f,size.height*.2f); quadraticTo(size.width*.42f,size.height*.02f,size.width*.26f,size.height*.08f); quadraticTo(size.width*.30f,size.height*.25f,size.width*.48f,size.height*.2f); close() }
                drawPath(leaf, Color(0xFF4F8D50))
                drawCircle(Color(0xFF3F7C43), radius=size.width*.08f, center=Offset(size.width*.53f,size.height*.13f))

                timePaint.textSize = 11.sp.toPx()
                val native = drawContext.canvas.nativeCanvas
                if (onBreak) {
                    native.drawCenteredText(time, size.width / 2f, ovalCy - size.height * 0.085f, timePaint)
                    native.drawCenteredText("\u2615", size.width / 2f, ovalCy + size.height * 0.105f, timePaint)
                } else {
                    native.drawCenteredText(time, size.width / 2f, ovalCy, timePaint)
                }

            }
            // Which session this is (▶ while stopped), as before.
            Box(
                Modifier.align(Alignment.TopEnd).size(19.dp).background(Color.White, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (manager.running) manager.round.toString() else "▶",
                    color = Color(0xFF9E332E), fontSize = 10.sp, lineHeight = 10.sp, fontWeight = FontWeight.Bold,
                )
            }
            // A tiny cross in the other corner; its touch area is larger than what is drawn.
            Box(
                Modifier.align(Alignment.TopStart).size(26.dp).clickable { manager.pause(); manager.dismissed = true },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.size(13.dp)) {
                    drawCircle(Color.White.copy(alpha = 0.9f))
                    val a = size.width * 0.32f
                    val z = size.width * 0.68f
                    drawLine(Color(0xFF9E332E), Offset(a, a), Offset(z, z), 1.3.dp.toPx())
                    drawLine(Color(0xFF9E332E), Offset(z, a), Offset(a, z), 1.3.dp.toPx())
                }
            }
        }
    }
}

/** Draws [text] so that the middle of its glyph bounds (not of the line box) sits exactly on ([cx], [cy]). */
private fun android.graphics.Canvas.drawCenteredText(text: String, cx: Float, cy: Float, paint: android.graphics.Paint) {
    val bounds = android.graphics.Rect()
    paint.getTextBounds(text, 0, text.length, bounds)
    drawText(text, cx, cy - bounds.exactCenterY(), paint)
}
