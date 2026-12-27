package app.pdfreader.ui

import android.content.res.Configuration
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import app.pdfreader.ai.AiTask
import app.pdfreader.ui.l10n.LocalStrings

/**
 * The half-pill on the LEFT edge of the screen (everywhere in the app) that stands for a task whose sheet was pulled
 * down: it says what is being made, turns into "ready – open" when it is finished, and opens the sheet / result on tap.
 */
@Composable
fun AiJobPill(ai: AiUi, hidden: Boolean, onTap: () -> Unit, modifier: Modifier = Modifier) {
    val fa = LocalStrings.current.isFa
    val shown = hidden && (ai is AiUi.Loading || ai is AiUi.Streaming || ai is AiUi.Done || ai is AiUi.Error)
    val task: AiTask? = when (ai) {
        is AiUi.Loading -> ai.task
        is AiUi.Streaming -> ai.task
        is AiUi.Done -> ai.task
        else -> null
    }
    val translate = task == AiTask.TRANSLATE
    val label = when (ai) {
        is AiUi.Done -> (if (translate) (if (fa) "ترجمه آماده شد" else "Translation ready") else (if (fa) "جزوه آماده شد" else "Handout ready")) +
            (if (fa) " · باز کن" else " · open")
        is AiUi.Error -> if (fa) "انجام نشد · ببین" else "Failed · view"
        else -> if (translate) (if (fa) "در حال ترجمه" else "Translating") else (if (fa) "در حال ساخت جزوه" else "Making handout")
    }
    // The left edge, whatever the layout direction of the language.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(modifier.fillMaxSize()) {
            AnimatedVisibility(
                visible = shown,
                enter = slideInHorizontally { -it } + fadeIn(),
                exit = slideOutHorizontally { -it } + fadeOut(),
                modifier = Modifier.align(Alignment.CenterStart)
                    // Level with the page ribbon on the right edge (which moves down a bit in landscape).
                    .padding(top = if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) 88.dp else 0.dp),
            ) {
                // A narrow tab standing on the edge, like the page tab on the right: the text runs upwards along it.
                Surface(
                    modifier = Modifier.clickable(onClick = onTap),
                    shape = RoundedCornerShape(topEnd = 18.dp, bottomEnd = 18.dp),
                    color = if (ai is AiUi.Error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                    tonalElevation = 4.dp,
                    shadowElevation = 6.dp,
                ) {
                    Column(
                        Modifier.padding(start = 4.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.alongTheEdge(),
                        )
                        when (ai) {
                            is AiUi.Done -> Icon(Icons.Default.CheckCircle, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                            is AiUi.Error -> Icon(Icons.Default.Error, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                            else -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}

/** The same side tab for a quiz that was pulled down while it was being made. */
@Composable
fun QuizJobPill(below: Boolean, onTap: (QuizJob.Request) -> Unit) {
    val fa = LocalStrings.current.isFa
    val request = QuizJob.request
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(Modifier.fillMaxSize()) {
            AnimatedVisibility(
                visible = request != null && !QuizJob.screenOpen,
                enter = slideInHorizontally { -it } + fadeIn(),
                exit = slideOutHorizontally { -it } + fadeOut(),
                // Under the handout / translation tab when both are running.
                modifier = Modifier.align(Alignment.CenterStart).padding(top = if (below) 420.dp else 0.dp),
            ) {
                Surface(
                    modifier = Modifier.clickable { QuizJob.request?.let(onTap) },
                    shape = RoundedCornerShape(topEnd = 18.dp, bottomEnd = 18.dp),
                    color = if (QuizJob.failed) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                    shadowElevation = 6.dp,
                ) {
                    Column(
                        Modifier.padding(start = 4.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            when {
                                QuizJob.failed -> if (fa) "انجام نشد · ببین" else "Failed · view"
                                QuizJob.done -> if (fa) "آزمون آماده شد · باز کن" else "Quiz ready · open"
                                else -> if (fa) "در حال تولید آزمون" else "Making the quiz"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            modifier = Modifier.alongTheEdge(),
                        )
                        if (!QuizJob.done) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    }
                }
            }
        }
    }
}

/** Lays the content out turned a quarter turn (reading from the bottom up), taking the room a turned box needs. */
private fun Modifier.alongTheEdge(maxLength: Dp = 230.dp): Modifier =
    this
        .layout { measurable, constraints ->
            val p = measurable.measure(Constraints(minWidth = 0, maxWidth = maxLength.roundToPx(), minHeight = 0, maxHeight = constraints.maxHeight))
            layout(p.height, p.width) {
                p.place(x = -(p.width / 2 - p.height / 2), y = -(p.height / 2 - p.width / 2))
            }
        }
        .rotate(-90f)
