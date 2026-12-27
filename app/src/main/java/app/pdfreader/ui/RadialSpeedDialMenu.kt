package app.pdfreader.ui

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Model class for an item inside the Radial Speed Dial Menu.
 */
class RadialSpeedDialItem(
    val icon: AppIcon,
    val label: String,
    // Stable, language-independent identity for demo bounds reporting.
    val id: String = "",
    val accent: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * Animated Radial Speed Dial Menu (Floating Action Button):
 * - Single main FAB anchored at the bottom center.
 * - Rotating Sparkle/Close icon (180-degree rotation).
 * - Smooth semi-circular / radial pop-out of tool buttons with short, lightweight tweens.
 * - Semi-transparent backdrop scrim that closes the menu on tap.
 * - Haptic feedback on button clicks.
 */
@Composable
fun RadialSpeedDialMenu(
    expanded: Boolean,
    onToggle: (Boolean) -> Unit,
    items: List<RadialSpeedDialItem>,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 16.dp,
    onFabBounds: (Offset) -> Unit = {},
    onItemBounds: (String, Offset) -> Unit = { _, _ -> },
) {
    val haptic = LocalHapticFeedback.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val density = LocalDensity.current


    // Main FAB rotation from 0 to 180 degrees
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(durationMillis = 150),
        label = "fab_rotation",
    )

    // Semi-circular angular distribution. Landscape has lots of width but little height, so the arc is flatter
    // (almost 180 degrees) and the radius is derived from the button size: neighbours never overlap.
    val count = items.size
    val screenHeightDp = configuration.screenHeightDp
    val radiusDp = remember(count, isLandscape, screenHeightDp) {
        val buttonDp = 52f
        val gapDp = 10f
        val span = if (isLandscape) 170.0 else 150.0
        val step = if (count <= 1) 0.0 else span / (count - 1)
        val needed = if (count <= 1) 100f
        else ((buttonDp + gapDp) / (2.0 * sin(Math.toRadians(step / 2.0)))).toFloat()
        // Keep the top button on screen: FAB (58) + bottom padding + half button + system bar allowance.
        val maxByHeight = (screenHeightDp - 58f - 24f - buttonDp / 2f - 48f).coerceAtLeast(90f)
        // Never smaller than `needed` (that is what prevents overlap); otherwise the pleasant default, clipped to the screen.
        maxOf(needed, minOf(if (isLandscape) 110f else 135f, maxByHeight))
    }
    val radiusPx = with(density) { radiusDp.dp.toPx() }
    val angles = remember(count, isLandscape) {
        if (count <= 1) listOf(90.0)
        else {
            val span = if (isLandscape) 170.0 else 150.0
            val startAngle = 90.0 + span / 2.0
            val step = span / (count - 1).toDouble()
            List(count) { i -> startAngle - (i * step) }
        }
    }

    Box(modifier = modifier) {
        // Translucent backdrop scrim layer
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(180)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onToggle(false)
                    }
            )
        }

        // Radial speed dial container anchored at bottom center
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = if (isLandscape) 8.dp else bottomPadding),
            contentAlignment = Alignment.Center,
        ) {
            // Render Radial Buttons
            items.forEachIndexed { index, item ->
                val angleDeg = angles.getOrElse(index) { 90.0 }
                val angleRad = Math.toRadians(angleDeg)

                // A single short tween replaces one coroutine + spring + stagger delay per item.
                // The old implementation added up to ~170 ms of artificial delay before the last
                // tool even began to appear, and repeatedly restarted Animatable work on recomposition.
                val anim by animateFloatAsState(
                    targetValue = if (expanded) 1f else 0f,
                    animationSpec = tween(durationMillis = 145),
                    label = "tool_item_$index",
                )
                if (expanded || anim > 0.01f) {
                    val currentDist = radiusPx * anim
                    val offsetX = (currentDist * cos(angleRad)).roundToInt()
                    val offsetY = (-currentDist * sin(angleRad)).roundToInt()

                    // Icon-only radial button (label kept for a11y via contentDescription)
                    Surface(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onToggle(false)
                            item.onClick()
                        },
                        shape = CircleShape,
                        color = if (item.accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = if (item.accent) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                        shadowElevation = 6.dp,
                        tonalElevation = 4.dp,
                        modifier = Modifier
                            .offset { IntOffset(offsetX, offsetY) }
                            .scale(anim.coerceIn(0f, 1.08f))
                            .alpha(anim.coerceIn(0f, 1f))
                            .size(52.dp)
                            .onGloballyPositioned { c ->
                                onItemBounds(item.id.ifEmpty { item.label }, c.positionInRoot() + Offset(c.size.width / 2f, c.size.height / 2f))
                            },
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                            AppIconView(
                                icon = item.icon,
                                tint = if (item.accent) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
                                size = 24.dp,
                            )
                        }
                    }
                }
            }

            // Main FAB
            FloatingActionButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onToggle(!expanded)
                },
                shape = CircleShape,
                containerColor = if (expanded) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.primary,
                contentColor = if (expanded) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onPrimary,
                elevation = FloatingActionButtonDefaults.elevation(
                    defaultElevation = 8.dp,
                    pressedElevation = 12.dp,
                ),
                modifier = Modifier
                    .onGloballyPositioned { c ->
                        onFabBounds(c.positionInRoot() + Offset(c.size.width / 2f, c.size.height / 2f))
                    }
                    .size(58.dp)
                    .rotate(rotation),
            ) {
                if (rotation < 90f) {
                    // Closed state: Modern AI / Sparkles Icon
                    AppIconView(
                        icon = AppIcon.Sparkle,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        size = 28.dp,
                    )
                } else {
                    // Opened state: Clean Close (✕) glyph
                    Text(
                        text = "✕",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}
