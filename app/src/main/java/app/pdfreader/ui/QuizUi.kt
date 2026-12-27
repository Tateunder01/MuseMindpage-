package app.pdfreader.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch

data class QuizConfig(
    val fromPage: Int,
    val toPage: Int,
    val level: String = "medium", // easy | medium | hard
    val count: Int = 5,
    val kind: String = "both", // mc | essay | both
)

/** In a Persian quiz every number is written with Persian digits (and the decimal / percent signs that go with them). */
internal fun quizNum(isFa: Boolean, text: String): String {
    if (!isFa) return text
    val sb = StringBuilder(text.length)
    for ((i, c) in text.withIndex()) {
        sb.append(
            when {
                c in '0'..'9' -> '۰' + (c - '0')
                c == '.' && i > 0 && i + 1 < text.length && text[i - 1] in '0'..'9' && text[i + 1] in '0'..'9' -> '٫'
                c == '%' -> '٪'
                else -> c
            },
        )
    }
    return sb.toString()
}

sealed class QuizItem {
    abstract val question: String
    abstract val explanation: String

    data class Mc(
        override val question: String,
        val options: List<String>,
        val correctIndex: Int,
        override val explanation: String,
    ) : QuizItem()

    data class Essay(
        override val question: String,
        override val explanation: String,
    ) : QuizItem()
}

/** The AI's judgement of a written answer: [level] is CORRECT, PARTIAL or WRONG. */
class EssayVerdict(val level: String, val feedback: String)

/** Reads "VERDICT: CORRECT|PARTIAL|WRONG" and the comment under it; null when the answer has no verdict line. */
fun parseEssayVerdict(raw: String): EssayVerdict? {
    val text = raw.replace("*", "")
    val m = Regex("(?im)^\\s*VERDICT\\s*:\\s*(CORRECT|PARTIAL|WRONG)\\b[^\\n]*").find(text) ?: return null
    return EssayVerdict(m.groupValues[1].uppercase(), text.removeRange(m.range).trim())
}

/**
 * Parses a structured quiz block produced by the study/quiz prompts.
 *
 * Expected shape:
 * ### Q1 [MC]
 * question
 * A) ...
 * B) ...
 * **Answer:** B
 * **Explain:** ...
 *
 * ### Q2 [ESSAY]
 * question
 * **Answer:** ...
 */
/**
 * Keeps only the questions of the kind the user asked for ("mc" or "essay"; "both" keeps everything).
 * The model sometimes mixes in an essay question although only multiple-choice was selected.
 */
fun filterQuizKind(items: List<QuizItem>, kind: String, limit: Int = Int.MAX_VALUE): List<QuizItem> {
    val kept = when (kind) {
        "mc" -> items.filterIsInstance<QuizItem.Mc>()
        "essay" -> items.filterIsInstance<QuizItem.Essay>()
        else -> items
    }
    return kept.distinctBy { it.question.trim() }.take(limit)
}

/**
 * Removes template placeholders the model sometimes copies literally: "<question>", "<open-ended question>", "<option>",
 * their HTML-escaped / angle-quote forms and any invisible bidi marks around them.
 */
private val QUIZ_PLACEHOLDER = Regex(
    "(?i)(?:<|&lt;|\\u2039|\\u3008|\\u300A|\\uFF1C)[\\s\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]*" +
        "(?:the\\s+)?(?:open[- ]?ended\\s+|essay\\s+|mc\\s+)?(?:question|option|answer|explanation|explain)(?:\\s+text)?" +
        "[\\s\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]*(?:>|&gt;|\\u203A|\\u3009|\\u300B|\\uFF1E)"
)

private fun cleanQuizText(t: String): String =
    t.replace(QUIZ_PLACEHOLDER, " ")
        .replace(Regex("(?i)^\\s*\\(\\s*(?:the\\s+)?(?:open-ended\\s+)?(?:question|option)(?:\\s+text)?\\s*\\)\\s*"), "")
        .replace(Regex("\\s{2,}"), " ")
        .trim()

fun parseQuizItems(md: String): List<QuizItem> {
    val parts = md.split(Regex("(?m)^###\\s+Q\\d+.*$"))
    if (parts.size < 2) return emptyList()
    val headers = Regex("(?m)^###\\s+Q\\d+\\s*\\[(MC|ESSAY)\\]", RegexOption.IGNORE_CASE)
        .findAll(md).map { it.groupValues[1].uppercase() }.toList()
    val out = ArrayList<QuizItem>()
    for (i in 1 until parts.size) {
        val block = parts[i].trim()
        if (block.isEmpty()) continue
        val kind = headers.getOrNull(i - 1) ?: if (Regex("(?m)^[A-D]\\)").containsMatchIn(block)) "MC" else "ESSAY"
        val answerLine = Regex("(?im)^\\*\\*Answer:\\*\\*\\s*(.+)$").find(block)?.groupValues?.get(1)?.trim().orEmpty()
        val explain = Regex("(?im)^\\*\\*Explain:\\*\\*\\s*(.+)$").find(block)?.groupValues?.get(1)?.trim()
            ?: Regex("(?im)^\\*\\*Answer:\\*\\*\\s*[A-D]\\s*[\n\r]+([\\s\\S]+)$").find(block)?.groupValues?.get(1)?.trim().orEmpty()
        val bodyLines = block.lines()
            .filterNot { it.trim().startsWith("**Answer:", ignoreCase = true) || it.trim().startsWith("**Explain:", ignoreCase = true) }
        if (kind == "MC") {
            val opts = bodyLines.mapNotNull { line ->
                val m = Regex("^\\s*([A-D])\\)\\s*(.+)$").find(line.trim()) ?: return@mapNotNull null
                cleanQuizText(m.groupValues[2])
            }
            val q = bodyLines
                .filterNot { Regex("^\\s*[A-D]\\)\\s*").containsMatchIn(it) }
                .joinToString(" ") { it.trim() }
                .let { cleanQuizText(it) }
            val letter = answerLine.trim().firstOrNull()?.uppercaseChar()
            val idx = when (letter) {
                'A' -> 0; 'B' -> 1; 'C' -> 2; 'D' -> 3
                else -> answerLine.toIntOrNull()?.minus(1) ?: 0
            }.coerceIn(0, (opts.size - 1).coerceAtLeast(0))
            if (q.isNotBlank() && opts.size >= 2) {
                out += QuizItem.Mc(q, opts, idx, cleanQuizText(explain.ifBlank { answerLine }))
            }
        } else {
            val q = cleanQuizText(bodyLines.joinToString(" ") { it.trim() })
            if (q.isNotBlank()) out += QuizItem.Essay(q, cleanQuizText(answerLine.ifBlank { explain }))
        }
    }
    return out
}

private val quizIntMapSaver = androidx.compose.runtime.saveable.Saver<androidx.compose.runtime.snapshots.SnapshotStateMap<Int, Int>, List<Int>>(
    save = { m -> m.entries.flatMap { listOf(it.key, it.value) } },
    restore = { l -> mutableStateMapOf<Int, Int>().also { m -> var i = 0; while (i + 1 < l.size) { m[l[i]] = l[i + 1]; i += 2 } } },
)
private val quizBoolMapSaver = androidx.compose.runtime.saveable.Saver<androidx.compose.runtime.snapshots.SnapshotStateMap<Int, Boolean>, List<Int>>(
    save = { m -> m.entries.filter { it.value }.map { it.key } },
    restore = { l -> mutableStateMapOf<Int, Boolean>().also { m -> l.forEach { m[it] = true } } },
)

/** In-process store: chosen answers survive a layout change that rebuilds the screen (e.g. rotating the phone). */
private class QuizSession {
    val selected = mutableStateMapOf<Int, Int>()
    val answers = mutableStateMapOf<Int, String>()
    val verdicts = mutableStateMapOf<Int, EssayVerdict>()
    val sampleShown = mutableStateMapOf<Int, Boolean>()
    var index by mutableStateOf(0)
    var autoOpened by mutableStateOf(false)
}

private object QuizAnswerStore {
    val sessions = HashMap<String, QuizSession>()
    val selected = HashMap<String, androidx.compose.runtime.snapshots.SnapshotStateMap<Int, Int>>()
    val guide = HashMap<String, androidx.compose.runtime.snapshots.SnapshotStateMap<Int, Boolean>>()
}

@Composable
fun QuizItemsView(items: List<QuizItem>, isFa: Boolean) {
    val sig = items.size.toString() + "|" + items.joinToString("|") { it.question.hashCode().toString() }.hashCode()
    val selected = remember(sig) { QuizAnswerStore.selected.getOrPut(sig) { mutableStateMapOf<Int, Int>() } }
    val guideOpen = remember(sig) { QuizAnswerStore.guide.getOrPut(sig) { mutableStateMapOf<Int, Boolean>() } }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items.forEachIndexed { index, item ->
            when (item) {
                is QuizItem.Mc -> McQuestionCard(
                    index = index,
                    item = item,
                    selectedIndex = selected[index],
                    guideOpen = guideOpen[index] == true,
                    isFa = isFa,
                    onSelect = { opt ->
                        selected[index] = opt
                        guideOpen[index] = true
                    },
                    onToggleGuide = { guideOpen[index] = !(guideOpen[index] ?: false) },
                )
                is QuizItem.Essay -> EssayQuestionCard(
                    index = index,
                    item = item,
                    guideOpen = guideOpen[index] == true,
                    isFa = isFa,
                    onToggleGuide = { guideOpen[index] = !(guideOpen[index] ?: false) },
                )
            }
        }
        // The multiple-choice questions are graded (also in a mixed quiz): the score appears after the last answer.
        val mcIdx = items.indices.filter { items[it] is QuizItem.Mc }
        if (mcIdx.isNotEmpty()) {
            val total = mcIdx.size
            val answered = mcIdx.count { selected[it] != null }
            if (answered >= total) {
                val correct = mcIdx.count { i -> (items[i] as QuizItem.Mc).correctIndex == selected[i] }
                QuizScoreCard(correct = correct, total = total, isFa = isFa)
            } else {
                Text(
                    if (isFa) "پاسخ داده‌شده: $answered از $total سؤال تستی" else "Answered: $answered of $total multiple-choice",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun QuizScoreCard(correct: Int, total: Int, isFa: Boolean) {
    val percent = if (total > 0) Math.round(correct * 100f / total) else 0
    val outOf20 = if (total > 0) Math.round(correct * 200f / total) / 10f else 0f
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                if (isFa) "نمرهٔ آزمون" else "Your score",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Text(
                quizNum(isFa, if (isFa) "$correct از $total" else "$correct / $total"),
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Text(
                quizNum(isFa, if (isFa) "${percent}%  ·  ${outOf20} از 20" else "$percent%  ·  $outOf20 / 20"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

@Composable
private fun McQuestionCard(
    index: Int,
    item: QuizItem.Mc,
    selectedIndex: Int?,
    guideOpen: Boolean,
    isFa: Boolean,
    onSelect: (Int) -> Unit,
    onToggleGuide: () -> Unit,
) {
    val revealed = selectedIndex != null
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "${index + 1}. ${item.question}",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            )
            item.options.forEachIndexed { oi, opt ->
                val isCorrect = oi == item.correctIndex
                val isSelected = selectedIndex == oi
                val borderColor = when {
                    !revealed -> MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                    isCorrect -> MaterialTheme.colorScheme.primary
                    isSelected -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                }
                val bg = when {
                    !revealed -> MaterialTheme.colorScheme.surface
                    isCorrect -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                    isSelected -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                    else -> MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, borderColor, RoundedCornerShape(12.dp))
                        .clickable(enabled = !revealed) { onSelect(oi) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("${'A' + oi})", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text(opt, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    if (revealed && isCorrect) {
                        Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    } else if (revealed && isSelected && !isCorrect) {
                        Icon(Icons.Default.Close, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    }
                }
                // recolor via surface wrapper for selected states
                if (revealed && (isCorrect || isSelected)) {
                    // visual already via border; keep simple
                }
                Spacer(Modifier.height(0.dp))
            }
            GuideRow(
                open = guideOpen,
                label = if (isFa) "راهنما / پاسخ" else "Guide / Answer",
                onToggle = onToggleGuide,
            ) {
                val letter = ('A' + item.correctIndex).toString()
                Text(
                    if (isFa) "پاسخ درست: گزینه $letter" else "Correct: $letter",
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (item.explanation.isNotBlank()) {
                    Text(item.explanation, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun EssayQuestionCard(
    index: Int,
    item: QuizItem.Essay,
    guideOpen: Boolean,
    isFa: Boolean,
    onToggleGuide: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "${index + 1}. ${item.question}",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            )
            GuideRow(
                open = guideOpen,
                label = if (isFa) "پاسخ نمونه" else "Sample answer",
                onToggle = onToggleGuide,
            ) {
                Text(
                    item.explanation.ifBlank { if (isFa) "پاسخی ثبت نشده." else "No sample answer." },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun GuideRow(
    open: Boolean,
    label: String,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onToggle)
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Default.Lightbulb, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
            Text(label, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.tertiary)
            Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
        }
        AnimatedVisibility(visible = open) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    content()
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// One question at a time, on a dimmed page: previous on the left, next on the right.
// ---------------------------------------------------------------------------------------------------------------

/**
 * The quiz as a session. A card on the page opens the question box ([QuizDialog]): the rest of the screen is dimmed, one
 * question is shown, multiple choice is answered by a tap, a written answer is typed into a small chat and judged by the AI
 * ([grade] returns the model's text for "question, sample answer, the person's answer", or null when it failed).
 */
@Composable
fun QuizSessionView(
    items: List<QuizItem>,
    isFa: Boolean,
    grade: (suspend (question: String, sample: String, answer: String) -> String?)?,
    onFinish: (() -> Unit)? = null,
) {
    val sig = items.size.toString() + "|" + items.joinToString("|") { it.question.hashCode().toString() }.hashCode()
    val session = remember(sig) { QuizAnswerStore.sessions.getOrPut(sig) { QuizSession() } }
    // With [onFinish] there is no page in between: the questions come up at once, and closing the quiz leaves the screen.
    var open by remember(sig) { mutableStateOf(onFinish != null) }
    LaunchedEffect(sig) {
        if (onFinish == null && !session.autoOpened) { session.autoOpened = true; open = true }
    }
    if (onFinish != null) {
        if (open) QuizDialog(items, session, isFa, grade) { open = false; onFinish() }
        return
    }
    val answered = items.indices.count { session.selected[it] != null || session.verdicts[it] != null }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                if (isFa) "آزمون آماده است" else "Your quiz is ready",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            )
            Text(
                quizNum(isFa, if (isFa) "${items.size} سؤال · $answered پاسخ داده‌شده" else "${items.size} questions · $answered answered"),
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(onClick = { open = true }) {
                Text(if (answered == 0) (if (isFa) "شروع آزمون" else "Start the quiz") else (if (isFa) "ادامهٔ آزمون" else "Continue"))
            }
        }
    }
    if (open) QuizDialog(items, session, isFa, grade) { open = false }
}

@Composable
private fun QuizDialog(
    items: List<QuizItem>,
    session: QuizSession,
    isFa: Boolean,
    grade: (suspend (String, String, String) -> String?)?,
    onClose: () -> Unit,
) {
    val total = items.size
    val finished = session.index >= total
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // Clean app-theme backdrop (no black void behind the card); a tap outside the card or Back closes the quiz.
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onClose() }
                .padding(14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 6.dp,
                modifier = Modifier.fillMaxWidth().heightIn(max = 640.dp).pointerInput(Unit) { detectTapGestures { } },
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // top: close, "3 of 10", progress
                    Text(
                        if (finished) (if (isFa) "پایان آزمون" else "Finished")
                        else quizNum(isFa, if (isFa) "سؤال ${session.index + 1} از $total" else "Question ${session.index + 1} of $total"),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LinearProgressIndicator(
                        progress = { (if (finished) total else session.index).toFloat() / total.coerceAtLeast(1) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (finished) {
                        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                            QuizResultPane(items, session, isFa)
                        }
                        OutlinedButton(onClick = { session.index = 0 }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (isFa) "مرور سؤال‌ها" else "Review the questions")
                        }
                    } else {
                        val item = items[session.index]
                        key(session.index) {
                            Column(
                                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(item.question, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
                                when (item) {
                                    is QuizItem.Mc -> McPane(session, session.index, item, isFa)
                                    is QuizItem.Essay -> EssayChatPane(session, session.index, item, isFa, grade)
                                }
                            }
                        }
                    }
                    // previous on the LEFT, next on the RIGHT, whatever the language
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(
                                onClick = { if (session.index > 0) session.index-- },
                                enabled = session.index > 0,
                            ) { Text("‹  " + if (isFa) "قبلی" else "Previous") }
                            if (!finished) {
                                Button(onClick = { session.index++ }) {
                                    Text((if (session.index == total - 1) (if (isFa) "پایان" else "Finish") else (if (isFa) "بعدی" else "Next")) + "  ›")
                                }
                            } else {
                                Button(onClick = onClose) { Text(if (isFa) "بستن آزمون" else "Close the quiz") }
                            }
                        }
                    }
                }
            }
        }
    }
}


@Composable
private fun McPane(session: QuizSession, idx: Int, item: QuizItem.Mc, isFa: Boolean) {
    val selected = session.selected[idx]
    val revealed = selected != null
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item.options.forEachIndexed { oi, opt ->
            val isCorrect = oi == item.correctIndex
            val isSelected = selected == oi
            val borderColor = when {
                !revealed -> MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                isCorrect -> MaterialTheme.colorScheme.primary
                isSelected -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
            }
            val bg = when {
                revealed && isCorrect -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                revealed && isSelected -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f)
                else -> MaterialTheme.colorScheme.surface
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(bg)
                    .border(1.dp, borderColor, RoundedCornerShape(14.dp))
                    .clickable(enabled = !revealed) { session.selected[idx] = oi }
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("${'A' + oi})", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Text(opt, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                if (revealed && isCorrect) Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                else if (revealed && isSelected) Icon(Icons.Default.Close, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            }
        }
        if (revealed) {
            Text(
                if (selected == item.correctIndex) (if (isFa) "درست است." else "Correct.")
                else (if (isFa) "پاسخ درست: گزینهٔ ${'A' + item.correctIndex}" else "Correct answer: ${'A' + item.correctIndex}"),
                fontWeight = FontWeight.SemiBold,
                color = if (selected == item.correctIndex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
            if (item.explanation.isNotBlank()) Text(item.explanation, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ChatBubble(text: String, mine: Boolean, tint: Color? = null) {
    // "mine" is the person's side (the start), the AI's answer is on the other side.
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.Start else Arrangement.End) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = tint ?: if (mine) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth(0.88f),
        ) {
            Text(text, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun EssayChatPane(
    session: QuizSession,
    idx: Int,
    item: QuizItem.Essay,
    isFa: Boolean,
    grade: (suspend (String, String, String) -> String?)?,
) {
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val given = session.answers[idx]
    val verdict = session.verdicts[idx]

    fun send() {
        val a = draft.trim()
        if (a.isEmpty() || busy || grade == null) return
        busy = true
        failed = false
        scope.launch {
            val raw = try { grade(item.question, item.explanation, a) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { null }
            val v = raw?.let(::parseEssayVerdict)
            if (v != null) { session.answers[idx] = a; session.verdicts[idx] = v } else failed = true
            busy = false
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (given != null && verdict != null) {
            ChatBubble(given, mine = true)
            val (label, color) = when (verdict.level) {
                "CORRECT" -> (if (isFa) "درست است" else "Correct") to MaterialTheme.colorScheme.primaryContainer
                "PARTIAL" -> (if (isFa) "تا حدی درست است" else "Partly correct") to MaterialTheme.colorScheme.tertiaryContainer
                else -> (if (isFa) "درست نیست" else "Not correct") to MaterialTheme.colorScheme.errorContainer
            }
            ChatBubble((label + (if (verdict.feedback.isNotBlank()) "\n\n" + verdict.feedback else "")), mine = false, tint = color)
        } else {
            if (grade != null) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(if (isFa) "پاسخ خود را بنویسید…" else "Write your answer…") },
                    minLines = 3,
                    maxLines = 8,
                    enabled = !busy,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { send() }, enabled = draft.isNotBlank() && !busy) {
                        Text(if (isFa) "ارسال پاسخ" else "Send answer")
                    }
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(if (isFa) "در حال بررسی…" else "Checking…", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (failed) {
                    Text(
                        if (isFa) "بررسی انجام نشد؛ دوباره بفرستید." else "Could not check it; send again.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        // the sample answer: always one tap away, after the answer or instead of it
        val shown = session.sampleShown[idx] == true
        TextButton(onClick = { session.sampleShown[idx] = !shown }) {
            Text(if (shown) (if (isFa) "پنهان کردن پاسخ نمونه" else "Hide the sample answer") else (if (isFa) "پاسخ نمونه" else "Sample answer"))
        }
        if (shown) {
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f), modifier = Modifier.fillMaxWidth()) {
                Text(
                    item.explanation.ifBlank { if (isFa) "پاسخی ثبت نشده." else "No sample answer." },
                    modifier = Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun StatPill(count: Int, label: String, color: Color, isFa: Boolean, modifier: Modifier = Modifier) {
    Surface(shape = RoundedCornerShape(16.dp), color = color, modifier = modifier) {
        Column(Modifier.padding(vertical = 10.dp, horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(quizNum(isFa, count.toString()), style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold))
            Text(label, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun QuizResultPane(items: List<QuizItem>, session: QuizSession, isFa: Boolean) {
    val mcIdx = items.indices.filter { items[it] is QuizItem.Mc }
    val essayIdx = items.indices.filter { items[it] is QuizItem.Essay }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (mcIdx.isNotEmpty()) {
            val answered = mcIdx.count { session.selected[it] != null }
            val correct = mcIdx.count { i -> (items[i] as QuizItem.Mc).correctIndex == session.selected[i] }
            if (answered >= mcIdx.size) QuizScoreCard(correct = correct, total = mcIdx.size, isFa = isFa)
            else Text(
                quizNum(
                    isFa,
                    if (isFa) "${mcIdx.size - answered} سؤال تستی هنوز بی‌پاسخ مانده است. با «قبلی» برگردید و پاسخ دهید."
                    else "${mcIdx.size - answered} multiple-choice question(s) are still unanswered. Go back with “Previous”.",
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (essayIdx.isNotEmpty()) {
            val v = essayIdx.mapNotNull { session.verdicts[it]?.level }
            val ok = v.count { it == "CORRECT" }
            val part = v.count { it == "PARTIAL" }
            val bad = v.count { it == "WRONG" }
            Text(
                if (isFa) "سؤال‌های تشریحی" else "Written questions",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatPill(ok, if (isFa) "درست" else "Correct", MaterialTheme.colorScheme.primaryContainer, isFa, Modifier.weight(1f))
                StatPill(part, if (isFa) "تا حدی درست" else "Partly", MaterialTheme.colorScheme.tertiaryContainer, isFa, Modifier.weight(1f))
                StatPill(bad, if (isFa) "نادرست" else "Not correct", MaterialTheme.colorScheme.errorContainer, isFa, Modifier.weight(1f))
            }
            if (v.size < essayIdx.size) {
                Text(
                    quizNum(
                        isFa,
                        if (isFa) "${essayIdx.size - v.size} سؤال تشریحی را هنوز پاسخ نداده‌اید." else "You have not answered ${essayIdx.size - v.size} written question(s) yet.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
