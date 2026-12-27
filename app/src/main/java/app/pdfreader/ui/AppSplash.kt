package app.pdfreader.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pdfreader.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.runtime.CompositionLocalProvider

/**
 * Opening animation: the app picture grows in, then "MindPage" is written letter by letter (it starts as a faint
 * ghost and every letter fills in and turns bold), and finally the line "A better way to learn" appears under it.
 */
@Composable
fun AppSplash(onDone: () -> Unit) {
    val word = "MindPage"
    val logoScale = remember { Animatable(0.55f) }
    val logoAlpha = remember { Animatable(0f) }
    val letters = remember { word.map { Animatable(0f) } }
    val tagline = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        scope.launch { logoAlpha.animateTo(1f, tween(700)) }
        logoScale.animateTo(1f, tween(1100, easing = FastOutSlowInEasing))
        delay(150)
        for (a in letters) {
            scope.launch { a.animateTo(1f, tween(420, easing = FastOutSlowInEasing)) }
            delay(190)
        }
        delay(450)
        tagline.animateTo(1f, tween(500))
        delay(1100)
        onDone()
    }

    // The splash is always laid out left-to-right so the letters of "MindPage" are never mirrored.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .pointerInput(Unit) {},
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Box(
                    Modifier
                        .size(168.dp)
                        .graphicsLayer {
                            scaleX = logoScale.value
                            scaleY = logoScale.value
                            alpha = logoAlpha.value
                        }
                        .clip(RoundedCornerShape(40.dp))
                        .background(colorResource(R.color.ic_background)),
                    contentAlignment = Alignment.Center,
                ) {
                    // The launcher foreground has a wide safe margin; draw it larger so the page fills the tile.
                    Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.requiredSize(250.dp))
                }
                Row(Modifier.padding(top = 34.dp), verticalAlignment = Alignment.CenterVertically) {
                    word.forEachIndexed { i, ch ->
                        val p = letters[i].value
                        Text(
                            ch.toString(),
                            fontSize = 46.sp,
                            fontWeight = FontWeight((200 + 700 * p).toInt().coerceIn(100, 900)),
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.10f + 0.90f * p),
                            modifier = Modifier.graphicsLayer {
                                val sc = 0.92f + 0.08f * p
                                scaleX = sc; scaleY = sc
                            },
                        )
                    }
                }
                Text(
                    "A better way to learn",
                    modifier = Modifier
                        .padding(top = 10.dp)
                        .graphicsLayer { alpha = tagline.value; translationY = (1f - tagline.value) * 10f },
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.6.sp,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}
