package com.georgevina.souschef

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

// Only views in this planner instance can be sources and destinations.
// The pointer stays at the common parent while the timeline scrolls, so a
// meal can leave the screen without ending a drag or using the clipboard.
internal class PlanDrag {
    val sources = mutableMapOf<PlanSource, LayoutCoordinates>()
    val targets = mutableMapOf<PlanTarget, LayoutCoordinates>()
    var viewport: LayoutCoordinates? = null
    var active by mutableStateOf<PlanSource?>(null)
    var point by mutableStateOf(Offset.Zero)
    var hover by mutableStateOf<PlanTarget?>(null)

    private fun LayoutCoordinates.contains(point: Offset) = isAttached && boundsInRoot().contains(point)
    fun sourceAt(point: Offset) = sources.entries.firstOrNull { it.value.contains(point) }?.key
    fun targetAt(point: Offset) = targets.entries.firstOrNull { it.value.contains(point) }?.key
    fun cancel() {
        active = null
        hover = null
    }
}

private fun <K> Modifier.register(registry: MutableMap<K, LayoutCoordinates>, key: K) = composed {
    DisposableEffect(registry, key) { onDispose { registry.remove(key) } }
    onGloballyPositioned { registry[key] = it }
}

internal fun Modifier.planSource(drag: PlanDrag?, source: PlanSource): Modifier =
    if (drag == null) this else register(drag.sources, source)

internal fun Modifier.planTarget(drag: PlanDrag, target: PlanTarget) = register(drag.targets, target)

@Composable
internal fun PlanDragArea(drag: PlanDrag, scroll: ScrollState, state: KitchenState,
                          hold: (PlanSource) -> Unit, drop: (PlanSource, PlanTarget) -> Unit,
                          content: @Composable () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val release by rememberUpdatedState(drop)
    val longPress by rememberUpdatedState(hold)
    var root by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val density = LocalDensity.current.density
    val source = drag.active
    BackHandler(source != null) { drag.cancel() }
    LaunchedEffect(drag.hover) {
        if (drag.hover != null) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    LaunchedEffect(source, scroll) {
        if (source != null) while (true) {
            withFrameNanos { }
            val viewport = drag.viewport?.takeIf { it.isAttached }?.boundsInRoot() ?: continue
            val point = drag.point
            if (!viewport.contains(point)) continue
            val threshold = minOf(44f * density, viewport.height / 4)
            val shift = when {
                point.y < viewport.top + threshold -> -6f
                point.y > viewport.bottom - threshold -> 6f
                else -> 0f
            }
            if (shift != 0f) {
                scroll.scrollBy(shift * density)
                drag.hover = drag.targetAt(point)
            }
        }
    }
    Box(Modifier.fillMaxSize().onGloballyPositioned { root = it }
        .pointerInput(drag, state.busy) {
            if (state.busy) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val origin = root?.positionInRoot() ?: return@awaitEachGesture
                val item = drag.sourceAt(down.position + origin) ?: return@awaitEachGesture
                val pressed = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                var moved = false
                drag.point = pressed.position + origin
                drag.active = item
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                try {
                    while (drag.active != null) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.singleOrNull { it.id == down.id } ?: break
                        if (change.isConsumed || event.changes.size != 1 || drag.active == null) break
                        change.consume()
                        drag.point = change.position + origin
                        if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                        val target = if (moved) drag.targetAt(drag.point) else null
                        drag.hover = target
                        if (!change.pressed) {
                            if (!moved) longPress(item) else if (target != null) release(item, target)
                            break
                        }
                    }
                } finally {
                    drag.cancel()
                }
            }
        }) {
        content()
        if (source != null) {
            val recipeId = when (source) {
                is PlanSource.Recipe -> source.id
                is PlanSource.Meal -> state.meals.find { it.id == source.id }?.recipeId
            }
            val recipe = state.recipes.find { it.id == recipeId }
            Surface(Modifier.offset {
                val at = drag.point - (root?.takeIf { it.isAttached }?.positionInRoot() ?: Offset.Zero)
                IntOffset((at.x - 94.dp.toPx()).roundToInt().coerceIn(0,
                    ((root?.size?.width ?: 0) - 188.dp.roundToPx()).coerceAtLeast(0)),
                    (at.y - 88.dp.toPx()).roundToInt().coerceAtLeast(0))
            }.width(188.dp), shadowElevation = 8.dp, shape = RoundedCornerShape(18.dp)) {
                Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (recipe != null) RecipeThumbnail(recipe)
                    Text(recipe?.title ?: "Meal", maxLines = 2, style = MaterialTheme.typography.titleSmall)
                }
            }
        }
    }
}
