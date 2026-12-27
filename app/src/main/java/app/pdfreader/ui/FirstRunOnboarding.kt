package app.pdfreader.ui

import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.os.Build
import android.widget.ImageView
import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.pdfreader.tts.NRect
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

/**
 * First-run guided tour over the REAL app: the bundled sample chapter is seeded into Recent,
 * an original orange fox mascot drops in, speaks (bundled narration, fa/en), and a pointer taps
 * Continue, the tools FAB and Read on the actual screens while the real PDF page highlights in
 * sync with the bundled Gemini reading clip. Highlight rectangles are hand-tuned from the sample
 * PDF's exact text geometry (normalized page coordinates), so they sit on the printed lines.
 */
enum class DemoStage {
    INTRO, LIBRARY, OPENING, TOOLS, LIVE, READ, TAP, READFA, QUIZTOOL, QUIZCARD,
    MORE, RANGEHANDOUT, RANGETRANSLATE, DONE
}

// Approved narration script (fa verbatim; en equivalent).
private fun demoLine(fa: Boolean, stage: DemoStage): String = when (stage) {
    DemoStage.INTRO -> if (fa) "سلام! من روباه مایندپیجم. بذار با یه کتاب واقعی نشونت بدم این برنامه چیکار می‌کنه."
        else "Hi! I'm your MindPage fox. Let me show you what this app does with a real book."
    DemoStage.OPENING, DemoStage.QUIZCARD -> ""
    DemoStage.LIBRARY -> if (fa) "فصل نمونه‌ت از قبل اینجاست. بزن بریم بازش کنیم."
        else "Your sample chapter is already here. Let's open it."
    DemoStage.TOOLS -> if (fa) "اینا ابزارهای مطالعه‌ان؛ یکی‌یکی بهت معرفیشون می‌کنم."
        else "These are your study tools; let me introduce them one by one."
    DemoStage.LIVE -> if (fa) "هرجا گیر کردی، با لایو همون لحظه از هوش مصنوعی بپرس و جواب رو بشنو."
        else "Whenever you get stuck, tap Live and ask the AI right away — you'll hear the answer."
    DemoStage.READ -> if (fa) "این صفحه رو با صدای طبیعی برات می‌خونه و هر خط رو هم‌زمان هایلایت می‌کنه."
        else "This reads the page aloud in a natural voice, highlighting every line as it goes."
    DemoStage.TAP -> if (fa) "روی هر کلمه یا جمله‌ای بزنی، معنیش رو همون‌جا بهت نشون می‌ده."
        else "Tap any word or sentence, and its meaning appears right there."
    DemoStage.READFA -> if (fa) "این یکی ترجمه‌ی صفحه رو با صدای طبیعی به زبون خودت می‌خونه."
        else "This one reads the page's translation aloud, in your own language, with a natural voice."
    DemoStage.QUIZTOOL -> if (fa) "با این دکمه از همون صفحه‌ها ازت آزمون تستی یا تشریحی می‌گیره. این یکی رو جواب بده!"
        else "With this button, it quizzes you from those same pages, multiple-choice or essay. Try this one!"
    DemoStage.MORE -> if (fa) "بقیه‌ی قابلیت‌ها اینجاست."
        else "The rest of the features live here."
    DemoStage.RANGEHANDOUT -> if (fa) "از هر صفحه تا هر صفحه‌ای که بخوای، از کتابت جزوه و خلاصه می‌سازی؛ با همون شکل‌ها، جدول‌ها و معادله‌هایی که توش هست."
        else "From any page to any page, turn your book into a handout or summary — with the same figures, tables and equations inside."
    DemoStage.RANGETRANSLATE -> if (fa) "این ترجمه‌ی بازه‌ایه؛ هر چند صفحه از کتابت رو انتخاب کنی ترجمه می‌کنه، حتی اگه توشون شکل و جدول باشه."
        else "This is range translation: pick any number of pages and it translates them, even if they contain figures and tables."
    DemoStage.DONE -> if (fa) "همه‌ی اینا روی هر کتابی که داری کار می‌کنه. فقط یه کلید رایگان از گوگل بگیر و شروع کن؛ برای استفاده‌ی بیشتر هم از پروژه‌های مختلف گوگل کلیدهای بیشتری بگیر."
        else "All of this works on any book you have. Just get one free key from Google and start; for more usage, get more keys from different Google projects."
}

private fun foxClipKey(stage: DemoStage): String = when (stage) {
    DemoStage.INTRO -> "intro"; DemoStage.LIBRARY, DemoStage.OPENING -> "library"
    DemoStage.TOOLS -> "tools"; DemoStage.LIVE -> "live"; DemoStage.READ -> "read"
    DemoStage.TAP -> "tap"; DemoStage.READFA -> "readfa"; DemoStage.QUIZTOOL -> "quiztool"
    DemoStage.MORE -> "more"; DemoStage.RANGEHANDOUT -> "rangehandout"
    DemoStage.RANGETRANSLATE -> "rangetranslate"
    DemoStage.QUIZCARD -> "quiztool"; DemoStage.DONE -> "done"
}

private fun foxClip(stage: DemoStage, fa: Boolean): String =
    "demo/fox2-${foxClipKey(stage)}-${if (fa) "fa" else "en"}.mp3"

// Legacy clip used only until the fox2 asset for that stage is uploaded.
private fun legacyFoxClip(stage: DemoStage, fa: Boolean): String? {
    val key = when (stage) {
        DemoStage.INTRO -> "intro"; DemoStage.LIBRARY -> "library"; DemoStage.TOOLS -> "tools"
        DemoStage.READ -> "read"; DemoStage.READFA -> "readfa"
        DemoStage.QUIZTOOL -> "quiz"; DemoStage.DONE -> "done"
        else -> return null
    }
    return "demo/fox-$key-${if (fa) "fa" else "en"}.mp3"
}

// Hand-tuned from the sample PDF text geometry (page 1, normalized l/t/r/b).
private val L1 = NRect(0.1000f, 0.0934f, 0.7984f, 0.1146f)
private val L2A = NRect(0.1000f, 0.1175f, 0.5735f, 0.1387f)
private val L2B = NRect(0.5791f, 0.1175f, 0.7841f, 0.1387f)
private val L3A = NRect(0.1000f, 0.1416f, 0.4757f, 0.1628f)
private val L3B = NRect(0.4814f, 0.1416f, 0.8291f, 0.1628f)
private val L4A = NRect(0.1000f, 0.1657f, 0.5600f, 0.1869f)
private val L4B = NRect(0.5650f, 0.1657f, 0.8003f, 0.1869f)
private val L5 = NRect(0.1000f, 0.1898f, 0.1852f, 0.2110f)
private val L6 = NRect(0.1000f, 0.2281f, 0.7963f, 0.2493f)
private val L7 = NRect(0.1000f, 0.2523f, 0.8121f, 0.2734f)

@Composable
fun DemoTour(
    fa: Boolean,
    sampleUri: Uri?,
    continueCenter: Offset? = null,
    fabCenter: Offset? = null,
    // Stable radial tool id -> measured absolute center (RTL-safe).
    toolCenters: Map<String, Offset> = emptyMap(),
    onOpenSample: (Uri) -> Unit,
    onHighlight: (List<NRect>) -> Unit,
    onRadial: (Boolean?) -> Unit,
    onMore: (Boolean?) -> Unit = {},
    onMoreSpotlight: (String?) -> Unit = {},
    // Hide reader top/side bars during the reading-highlight sub-phase.
    onBarsHidden: (Boolean) -> Unit = {},
    onFinish: () -> Unit,
    onOpenGuide: () -> Unit,
) {
    val context = LocalContext.current
    var stage by remember { mutableStateOf(DemoStage.INTRO) }
    var muted by remember { mutableStateOf(false) }
    var speaking by remember { mutableStateOf(false) }
    var quizAnswer by remember { mutableStateOf(-1) }
    val player = remember { arrayOfNulls<MediaPlayer>(1) }
    val continueNow = androidx.compose.runtime.rememberUpdatedState(continueCenter)
    val fabNow = androidx.compose.runtime.rememberUpdatedState(fabCenter)
    val sampleNow = androidx.compose.runtime.rememberUpdatedState(sampleUri)
    val toolNow = androidx.compose.runtime.rememberUpdatedState(toolCenters)
    DisposableEffect(Unit) { onDispose { player[0]?.release(); onHighlight(emptyList()); onRadial(null); onMore(null); onMoreSpotlight(null); onBarsHidden(false) } }
    LaunchedEffect(muted) { if (muted) { player[0]?.stop(); speaking = false } }

    suspend fun playAsset(name: String, fallbackMs: Long): Boolean {
        if (muted) { delay(minOf(fallbackMs, 2200)); return true }
        val mp = MediaPlayer()
        player[0] = mp
        return try {
            val fd = context.assets.openFd(name)
            mp.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length); fd.close()
            mp.prepare(); mp.start()
            // MP3 duration metadata can under-report (English intro was cut off
            // in-app though the file is complete): wait for actual playback end,
            // capped at reported duration + 3s. isPlaying also goes false on
            // stop() (Next/mute), so this never hangs the tour.
            val dur = mp.duration.toLong().coerceAtLeast(400)
            var waited = 0L
            while (mp.isPlaying && waited < dur + 3000) { delay(100); waited += 100 }
            delay(350)
            true
        } catch (_: Exception) { false } finally {
            try { mp.release() } catch (_: Exception) {}
            if (player[0] === mp) player[0] = null
        }
    }
    suspend fun foxSpeak(st: DemoStage) {
        speaking = true
        // Timed-silent fallback sized to the line, so the ring stays up while it "speaks".
        val fallbackMs = (demoLine(fa, st).length * 75L).coerceIn(1800, 9000)
        if (!playAsset(foxClip(st, fa), fallbackMs)) {
            val legacy = legacyFoxClip(st, fa)
            if (legacy == null || !playAsset(legacy, fallbackMs)) delay(fallbackMs)
        }
        speaking = false
    }

    // Keep (re)asserting the dial open until the tool's real bounds are measured;
    // the ring is only drawn from those bounds, never from fallback fractions.
    suspend fun awaitTool(id: String) {
        var waited = 0
        while (toolNow.value[id] == null && waited < 6000) {
            onRadial(true); delay(300); waited += 300
        }
        onRadial(true); delay(400)
    }

    LaunchedEffect(stage) {
        // Bars visible for explanations; only the reading clips hide them.
        onBarsHidden(false)
        // Ring the More-sheet row being explained (drawn inside the sheet itself).
        onMoreSpotlight(
            when (stage) {
                DemoStage.RANGEHANDOUT -> "rangehandout"
                DemoStage.RANGETRANSLATE -> "rangetranslate"
                else -> null
            }
        )
        when (stage) {
            // Silent until the fox has dropped in and landed; only then it speaks.
            DemoStage.INTRO -> { delay(3200); foxSpeak(stage); delay(800); stage = DemoStage.LIBRARY }
            DemoStage.LIBRARY -> {
                // Real Recent hero must be on screen (sample seeded) before we tap Continue.
                var waited = 0
                while (continueNow.value == null && waited < 6000) { delay(200); waited += 200 }
                foxSpeak(stage); delay(1100) // pointer tap pulse on Continue
                val uri = sampleNow.value
                if (uri != null) { onOpenSample(uri); stage = DemoStage.OPENING }
                else stage = DemoStage.DONE
            }
            DemoStage.OPENING -> { delay(1800); stage = DemoStage.TOOLS }
            DemoStage.TOOLS -> {
                var waited = 0
                while (fabNow.value == null && waited < 6000) { delay(200); waited += 200 }
                foxSpeak(stage); delay(700); onRadial(true); stage = DemoStage.LIVE
            }
            DemoStage.LIVE -> { awaitTool("live"); foxSpeak(stage); stage = DemoStage.READ }
            DemoStage.READ -> {
                awaitTool("read"); foxSpeak(stage)
                onRadial(false); onBarsHidden(true); delay(450)
                val hl = launch {
                    onHighlight(listOf(L1)); delay(4800)
                    onHighlight(listOf(L2A)); delay(4200)
                    onHighlight(listOf(L2B, L3A)); delay(4400)
                    onHighlight(listOf(L3B, L4A)); delay(4500)
                    onHighlight(listOf(L4B, L5)); delay(4500)
                    onHighlight(emptyList())
                }
                playAsset("demo/demo-read-en.m4a", 22400); hl.cancel(); onHighlight(emptyList())
                onBarsHidden(false); onRadial(true); stage = DemoStage.TAP
            }
            DemoStage.TAP -> { awaitTool("tap"); foxSpeak(stage); stage = DemoStage.READFA }
            DemoStage.READFA -> {
                awaitTool("readtranslate"); foxSpeak(stage)
                onRadial(false); onBarsHidden(true); delay(450)
                val hl = launch {
                    onHighlight(listOf(L1, L2A)); delay(6500)
                    onHighlight(listOf(L2B, L3A, L3B, L4A, L4B, L5)); delay(6500)
                    onHighlight(listOf(L6, L7)); delay(6000)
                    onHighlight(emptyList())
                }
                playAsset("demo/demo-read-fa.m4a", 18500); hl.cancel(); onHighlight(emptyList())
                onBarsHidden(false); onRadial(true); stage = DemoStage.QUIZTOOL
            }
            DemoStage.QUIZTOOL -> { awaitTool("quiz"); foxSpeak(stage); onRadial(false); stage = DemoStage.QUIZCARD }
            DemoStage.MORE -> {
                awaitTool("more"); foxSpeak(stage); delay(750)
                onRadial(false); onMore(true); stage = DemoStage.RANGEHANDOUT
            }
            DemoStage.RANGEHANDOUT -> { onMore(true); delay(800); foxSpeak(stage); stage = DemoStage.RANGETRANSLATE }
            DemoStage.RANGETRANSLATE -> {
                onMore(true); foxSpeak(stage); delay(650)
                onMore(false); stage = DemoStage.DONE
            }
            DemoStage.QUIZCARD -> { onMore(false); onRadial(false) }
            DemoStage.DONE -> { onMore(false); onRadial(false); foxSpeak(stage) }
        }
    }
    LaunchedEffect(quizAnswer) {
        if (quizAnswer >= 0 && stage == DemoStage.QUIZCARD) { delay(1600); stage = DemoStage.MORE }
    }

    Box(Modifier.fillMaxSize().pointerInput(stage) {
        awaitPointerEventScope { while (true) { awaitPointerEvent().changes.forEach { it.consume() } } }
    }) {
        if (stage == DemoStage.INTRO) {
            Box(Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color(0xFFF59A3C), Color(0xFFE86A1E), Color(0xFFD9622B)))
            ))
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                FoxMascot(Modifier.size(230.dp), speaking, animatedAsset = "demo/fox-intro.webp", repeatInfinite = false)
                Spacer(Modifier.height(18.dp))
                Text("MindPage", fontSize = 40.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text(if (fa) "یه راه بهتر برای یاد گرفتن" else "A better way to learn",
                    fontSize = 18.sp, color = Color.White.copy(alpha = 0.92f))
            }
        }

        // Pointer ring centered on the REAL measured control (fallback fractions only pre-layout).
        // Ring ONLY on a real measured control (menu visibly open). No fallback
        // fractions: a floating ring on the page text is worse than none.
        val ringCenter = when (stage) {
            DemoStage.LIBRARY -> continueCenter
            DemoStage.TOOLS -> fabCenter
            DemoStage.LIVE -> toolCenters["live"]
            DemoStage.READ -> if (speaking) toolCenters["read"] else null
            DemoStage.TAP -> toolCenters["tap"]
            DemoStage.READFA -> if (speaking) toolCenters["readtranslate"] else null
            DemoStage.QUIZTOOL -> toolCenters["quiz"]
            DemoStage.MORE -> toolCenters["more"]
            else -> null
        }
        if (ringCenter != null) DemoPointerAt(ringCenter)

        if (stage == DemoStage.QUIZCARD) {
            Surface(
                Modifier.align(Alignment.Center).fillMaxWidth().padding(horizontal = 22.dp),
                shape = RoundedCornerShape(24.dp), shadowElevation = 10.dp,
                color = MaterialTheme.colorScheme.surface,
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        run {
                            Text(if (fa) "آزمون" else "Quiz", fontWeight = FontWeight.Bold, fontSize = 19.sp)
                            Text(if (fa) "اگر سرعت جریان دو برابر شود، افت فشار تقریباً چقدر می‌شود؟"
                                else "If the flow velocity doubles, the pressure drop becomes roughly…")
                            val options = if (fa) listOf("دو برابر", "چهار برابر", "نصف") else listOf("Twice as large", "Four times larger", "Half as large")
                            options.forEachIndexed { i, opt ->
                                val correct = i == 1
                                Surface(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                        .clickable { quizAnswer = i },
                                    shape = RoundedCornerShape(14.dp),
                                    color = when {
                                        quizAnswer < 0 -> MaterialTheme.colorScheme.surfaceVariant
                                        correct -> Color(0xFFD9EAD3)
                                        i == quizAnswer -> Color(0xFFF4CCCC)
                                        else -> MaterialTheme.colorScheme.surfaceVariant
                                    },
                                ) { Text(opt, Modifier.padding(14.dp)) }
                            }
                            if (quizAnswer >= 0) Text(
                                if (quizAnswer == 1) (if (fa) "آفرین! چون ΔP با v² متناسبه." else "Exactly — ΔP grows with v².")
                                else (if (fa) "نه؛ چهار برابر می‌شه، چون ΔP با v² متناسبه." else "Not quite — four times, because ΔP grows with v²."),
                                fontWeight = FontWeight.SemiBold)
                        }
                }
            }
        }

        if (stage == DemoStage.DONE) {
            Surface(Modifier.align(Alignment.Center).fillMaxWidth().padding(horizontal = 22.dp),
                shape = RoundedCornerShape(24.dp), shadowElevation = 10.dp,
                color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    FoxMascot(Modifier.size(110.dp), speaking)
                    Text(if (fa) "همین کارها روی هر کتابی که داری اجرا می‌شه" else "All of this works on any book you have",
                        fontWeight = FontWeight.Bold, fontSize = 20.sp, textAlign = TextAlign.Center)
                    Text(if (fa) "فقط یه کلید API رایگان از گوگل بگیر و شروع کن. برای حجم بیشتر، از پروژه‌های جدا کلیدهای بیشتری بگیر."
                        else "Just get one free Google API key and start. For more volume, add keys from separate projects.",
                        textAlign = TextAlign.Center)
                    Button(onClick = onOpenGuide, Modifier.fillMaxWidth()) {
                        Text(if (fa) "راهنمای گرفتن کلید" else "Show me how to get a key")
                    }
                    TextButton(onClick = onFinish) { Text(if (fa) "ورود به برنامه" else "Enter the app") }
                }
            }
        }

        // Fox guide: small, bottom corner above the control bar, never over text/tools.
        // No speech bubble: the voice explains.
        if (stage != DemoStage.INTRO && stage != DemoStage.DONE) {
            Box(Modifier.align(Alignment.BottomStart).safeDrawingPadding()
                .padding(start = 10.dp, bottom = 92.dp)) {
                FoxMascot(Modifier.size(68.dp), speaking)
            }
        }

        // Bottom control bar in a pale-orange rounded frame: Skip + mute on the start
        // side, a prominent Next on the end side (RTL-aware via Row direction).
        Surface(
            Modifier.align(Alignment.BottomCenter).safeDrawingPadding()
                .fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            shape = RoundedCornerShape(22.dp), shadowElevation = 6.dp,
            color = Color(0xFFFFE3C7),
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { player[0]?.stop(); onFinish() }) {
                    Text(if (fa) "رد کردن" else "Skip", color = Color(0xFF9A4A00), fontWeight = FontWeight.SemiBold)
                }
                TextButton(onClick = { muted = !muted }) {
                    Text(if (muted) "🔇" else "🔊", fontSize = 17.sp)
                }
                Spacer(Modifier.weight(1f))
                if (stage != DemoStage.DONE && stage != DemoStage.QUIZCARD) {
                    Button(onClick = {
                        player[0]?.stop(); speaking = false; onHighlight(emptyList())
                        when (stage) {
                            DemoStage.LIBRARY -> {
                                val uri = sampleNow.value
                                if (uri != null) { onOpenSample(uri); stage = DemoStage.OPENING }
                                else stage = DemoStage.DONE
                            }
                            // Stage effects open/close the dial and More sheet themselves.
                            else -> stage = DemoStage.entries[(stage.ordinal + 1).coerceAtMost(DemoStage.DONE.ordinal)]
                        }
                    }, shape = RoundedCornerShape(16.dp)) {
                        Text(if (fa) "بعدی" else "Next", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun DemoPointerAt(center: Offset) {
    val density = LocalDensity.current
    // Force LTR: in RTL the parent Box anchors children top-RIGHT, so the
    // absolute x offset pushed the ring offscreen (Persian had no ring).
    // Measured centers are absolute px from the top-left in both languages.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(Modifier.fillMaxSize().zIndex(10f)) {
            val cx = with(density) { center.x.toDp() }
            val cy = with(density) { center.y.toDp() }
            Box(Modifier.align(Alignment.TopStart)
                .absoluteOffset(x = cx - 26.dp, y = cy - 26.dp)) { DemoPointerRing() }
        }
    }
}

@Composable
private fun DemoPointerRing() {
    val t = rememberInfiniteTransition(label = "pointer")
    val pulse by t.animateFloat(0.75f, 1.25f,
        infiniteRepeatable(tween(650, easing = LinearEasing), RepeatMode.Reverse), label = "pulse")
    Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(Color(0xFFE86A1E), radius = size.minDimension / 2 * pulse,
                style = Stroke(width = 4.dp.toPx()))
            drawCircle(Color(0xFFE86A1E), radius = 7.dp.toPx())
        }
    }
}

/**
 * Fox mascot: soft plush bitmap (assets/demo/fox-mascot.png) with breathing bob and a
 * speaking tilt; falls back to the original Canvas fox until the image is uploaded.
 */
@Composable
fun FoxMascot(modifier: Modifier = Modifier, speaking: Boolean = false,
    animatedAsset: String = "demo/fox-mascot.webp", repeatInfinite: Boolean = true) {
    val context = LocalContext.current
    // Preferred: animated 3D plush WebP (platform decoder, API 28+); then static PNG.
    val animated = remember {
        if (Build.VERSION.SDK_INT >= 28) try {
            val src = ImageDecoder.createSource(context.assets, animatedAsset)
            ImageDecoder.decodeDrawable(src) as? AnimatedImageDrawable
        } catch (_: Exception) { null } else null
    }
    DisposableEffect(animated) {
        animated?.repeatCount = if (repeatInfinite) AnimatedImageDrawable.REPEAT_INFINITE else 0
        animated?.start()
        onDispose { animated?.stop() }
    }
    val bitmap = remember {
        try {
            context.assets.open("demo/fox-mascot.png").use { BitmapFactory.decodeStream(it) }
        } catch (_: Exception) { null }
    }
    val t = rememberInfiniteTransition(label = "foxbob")
    val bob by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1500), RepeatMode.Reverse), label = "bob")
    val talk by t.animateFloat(-1f, 1f, infiniteRepeatable(tween(220), RepeatMode.Reverse), label = "talk")
    val animatedModifier = modifier.graphicsLayer {
        translationY = -6f * bob
        rotationZ = if (speaking) 2.2f * talk else 0.8f * (bob - 0.5f)
        val squash = 1f + 0.02f * bob
        scaleX = squash; scaleY = 2f - squash
    }
    if (animated != null) {
        AndroidView(factory = { ctx ->
            ImageView(ctx).apply {
                setImageDrawable(animated)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
        }, modifier = animatedModifier)
    } else if (bitmap != null) {
        Image(bitmap.asImageBitmap(), contentDescription = null,
            modifier = animatedModifier, contentScale = ContentScale.Fit)
    } else {
        CanvasFox(animatedModifier, speaking)
    }
}

/** Original orange fox mascot drawn with Canvas: blink, tail sway, wave, talking mouth. */
@Composable
private fun CanvasFox(modifier: Modifier = Modifier, speaking: Boolean = false) {
    val t = rememberInfiniteTransition(label = "fox")
    val blink by t.animateFloat(0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart), label = "blink")
    val sway by t.animateFloat(-1f, 1f, infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "sway")
    val mouth by t.animateFloat(0f, 1f, infiniteRepeatable(tween(180), RepeatMode.Reverse), label = "mouth")
    val eyeOpen = if (blink > 0.94f) 0.12f else 1f
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val orange = Color(0xFFF07D1A); val dark = Color(0xFFC75B12)
        val cream = Color(0xFFFFF3E2); val ink = Color(0xFF33231A)
        // Tail
        val tail = Path().apply {
            moveTo(w * 0.72f, h * 0.78f)
            quadraticBezierTo(w * (0.98f + 0.03f * sway), h * 0.62f, w * 0.90f, h * 0.38f)
            quadraticBezierTo(w * 0.80f, h * 0.60f, w * 0.62f, h * 0.66f)
            close()
        }
        drawPath(tail, orange)
        drawCircle(cream, w * 0.075f, Offset(w * 0.90f, h * 0.40f))
        // Body
        drawOval(orange, Offset(w * 0.28f, h * 0.60f), Size(w * 0.46f, h * 0.36f))
        drawOval(cream, Offset(w * 0.40f, h * 0.68f), Size(w * 0.22f, h * 0.24f))
        // Waving arm
        val wave = sin(sway * 1.6f) * 0.35f
        drawLine(orange, Offset(w * 0.70f, h * 0.68f),
            Offset(w * (0.88f + 0.05f * wave), h * (0.48f + 0.05f * cos(sway * 1.6f))),
            strokeWidth = w * 0.09f, cap = StrokeCap.Round)
        drawLine(orange, Offset(w * 0.32f, h * 0.70f), Offset(w * 0.20f, h * 0.86f),
            strokeWidth = w * 0.09f, cap = StrokeCap.Round)
        // Ears
        for (side in listOf(-1f, 1f)) {
            val cx = w * (0.5f + side * 0.24f)
            val ear = Path().apply {
                moveTo(cx - w * 0.13f, h * 0.30f)
                lineTo(cx + side * w * 0.05f, h * 0.04f)
                lineTo(cx + w * 0.15f, h * 0.28f)
                close()
            }
            drawPath(ear, orange)
            val inner = Path().apply {
                moveTo(cx - w * 0.06f, h * 0.27f)
                lineTo(cx + side * w * 0.04f, h * 0.12f)
                lineTo(cx + w * 0.08f, h * 0.26f)
                close()
            }
            drawPath(inner, dark)
        }
        // Head + cheeks
        drawOval(orange, Offset(w * 0.16f, h * 0.16f), Size(w * 0.68f, h * 0.52f))
        drawOval(cream, Offset(w * 0.24f, h * 0.42f), Size(w * 0.52f, h * 0.28f))
        // Eyes
        for (side in listOf(-1f, 1f)) {
            val cx = w * (0.5f + side * 0.17f)
            drawOval(ink, Offset(cx - w * 0.035f, h * 0.38f - h * 0.045f * eyeOpen),
                Size(w * 0.07f, h * 0.09f * eyeOpen))
            if (eyeOpen > 0.5f) drawCircle(Color.White, w * 0.014f, Offset(cx + w * 0.015f, h * 0.365f))
        }
        // Nose + mouth
        drawOval(ink, Offset(w * 0.465f, h * 0.50f), Size(w * 0.07f, h * 0.045f))
        val open = if (speaking) 0.02f + 0.05f * mouth else 0.012f
        drawOval(Color(0xFF8A3B12), Offset(w * 0.46f, h * 0.56f), Size(w * 0.08f, h * open))
        // Cheek blush
        drawCircle(Color(0xFFFFB27A), w * 0.045f, Offset(w * 0.27f, h * 0.50f))
        drawCircle(Color(0xFFFFB27A), w * 0.045f, Offset(w * 0.73f, h * 0.50f))
    }
}
