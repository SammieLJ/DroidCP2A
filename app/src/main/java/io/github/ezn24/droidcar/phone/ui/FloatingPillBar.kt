/*
 * Ported from Morphe Manager (GPL-3.0), https://github.com/MorpheApp/morphe-manager:
 * ui/screen/shared/FloatingPillBar.kt, GlassBlur.kt, GlassButtonDefaults.kt, CardBorder.kt.
 * Adapted for DroidCar: drawable icons, no tooltip / focus plumbing, haze 1.x API.
 */
@file:Suppress("ktlint:standard:function-naming", "ktlint:standard:property-naming")

package io.github.ezn24.droidcar.phone.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import kotlin.math.roundToInt

// ---- Glass (Morphe GlassBlur / GlassButtonDefaults / CardBorder) ----

/** What the bars floating over a page blur, handed down from the page they float over (null = solid). */
val LocalBackdropHaze = staticCompositionLocalOf<HazeState?> { null }

object Glass {
    @Composable
    fun containerColor(selected: Boolean = false): Color {
        val dark = isDarkTheme()
        val base = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
        val alpha = if (selected) (if (dark) 0.55f else 0.72f) else (if (dark) 0.35f else 0.6f)
        return base.copy(alpha = alpha)
    }

    @Composable
    fun contentColor(selected: Boolean = false): Color =
        if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant

    @Composable
    fun borderColor(selected: Boolean = false): Color {
        val dark = isDarkTheme()
        return if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = if (dark) 0.55f else 0.45f)
        } else {
            MaterialTheme.colorScheme.outline.copy(alpha = if (dark) 0.4f else 0.6f)
        }
    }
}

/** Fills a floating surface with the blurred page under its tint, or the tint on the background without a haze. */
@Composable
fun Modifier.glassFill(
    glass: Color,
    shape: Shape,
    haze: HazeState? = LocalBackdropHaze.current,
): Modifier {
    val screen = MaterialTheme.colorScheme.background
    val solid = glass.compositeOver(screen)
    if (haze == null) return background(solid, shape)
    return clip(shape).hazeEffect(
        state = haze,
        style =
            HazeStyle(
                backgroundColor = screen,
                tints = listOf(HazeTint(solid.copy(alpha = 0.55f))),
                blurRadius = 24.dp,
                noiseFactor = 0f,
                fallbackTint = HazeTint(solid),
            ),
    )
}

// ---- Floating pill (Morphe FloatingPillBar) ----

/** One tab of a [FloatingPillBar]. */
@Immutable
class FloatingPillItem(
    val icon: Int,
    val label: String,
    val selected: Boolean,
    val onClick: () -> Unit,
)

/**
 * Tabs on a glass pill floating over the bottom of the content, which scrolls on beneath it. One indicator springs
 * from the old tab to the new one and takes its width, instead of each tab swapping a highlight of its own.
 */
@Composable
fun FloatingPillBar(
    items: List<FloatingPillItem>,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal)),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                    .padding(bottom = Defaults.SpaceMedium, start = Defaults.SpaceLarge, end = Defaults.SpaceLarge)
                    .widthIn(max = PillInset * 2 + PillSlotMaxWidth * items.size)
                    .fillMaxWidth()
                    .height(FloatingPillHeight)
                    .glassFill(Glass.containerColor(), CircleShape)
                    .border(1.dp, Glass.borderColor(), CircleShape)
                    .padding(horizontal = PillInset),
        ) {
            val slots = remember { mutableStateMapOf<Int, IntRange>() }
            SelectionIndicator(
                span = slots[items.indexOfFirst { it.selected }],
                modifier = Modifier.align(AbsoluteAlignment.CenterLeft),
            )
            Row(modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                items.forEachIndexed { index, item ->
                    PillAction(
                        item = item,
                        modifier =
                            Modifier.onPlaced { c ->
                                val left = c.positionInParent().x.roundToInt()
                                slots[index] = left until left + c.size.width
                            },
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectionIndicator(
    span: IntRange?,
    modifier: Modifier = Modifier,
) {
    span ?: return
    val left by animateIntAsState(span.first, Animations.listSpring(), label = "pill_indicator_left")
    val width by animateIntAsState(span.last + 1 - span.first, Animations.listSpring(), label = "pill_indicator_width")
    val density = LocalDensity.current
    Box(
        modifier =
            modifier
                .absoluteOffset { IntOffset(left, 0) }
                .width(with(density) { width.toDp() })
                .height(PillActionHeight)
                .background(Glass.containerColor(selected = true), CircleShape)
                .border(1.dp, Glass.borderColor(selected = true), CircleShape),
    )
}

@Composable
private fun RowScope.PillAction(
    item: FloatingPillItem,
    modifier: Modifier = Modifier,
) {
    val content by animateColorAsState(Glass.contentColor(item.selected), label = "pill_action_content")
    val source = remember { MutableInteractionSource() }
    Column(
        modifier =
            modifier
                .weight(1f)
                .height(PillActionHeight)
                .pressScale(source)
                .clip(CircleShape)
                .clickable(source, ripple(), role = Role.Tab, onClick = rememberHapticClick(item.onClick))
                .semantics {
                    contentDescription = item.label
                    selected = item.selected
                },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(painterResource(item.icon), contentDescription = null, tint = content, modifier = Modifier.size(22.dp))
        Text(
            item.label,
            style = MaterialTheme.typography.labelSmall,
            color = content,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

/**
 * Lays [content] out under bars floating over its edges; their heights reach the content in the same pass so it
 * ends clear of them from the first frame (Morphe FloatingBarsLayout).
 */
@Composable
fun FloatingBarsLayout(
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    content: @Composable BoxScope.(topHeight: Dp, bottomHeight: Dp) -> Unit,
) {
    SubcomposeLayout(modifier) { constraints ->
        val barConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val top = subcompose("top", topBar).map { it.measure(barConstraints) }
        val bottom = subcompose("bottom", bottomBar).map { it.measure(barConstraints) }
        val topHeight = top.maxOfOrNull { it.height } ?: 0
        val bottomHeight = bottom.maxOfOrNull { it.height } ?: 0
        val body =
            subcompose("content") {
                Box(Modifier.fillMaxSize()) { content(this, topHeight.toDp(), bottomHeight.toDp()) }
            }.map { it.measure(constraints) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            body.forEach { it.place(0, 0) }
            top.forEach { it.place((constraints.maxWidth - it.width) / 2, 0) }
            bottom.forEach { it.place((constraints.maxWidth - it.width) / 2, constraints.maxHeight - it.height) }
        }
    }
}

private val FloatingPillHeight = 64.dp
private val PillActionHeight = 52.dp
private val PillInset = 6.dp
private val PillSlotMaxWidth = 96.dp
