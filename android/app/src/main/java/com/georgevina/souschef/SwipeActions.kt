package com.georgevina.souschef

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

// Only one appearance of a row owns the buttons, even if the same item
// appears in both a preview and the list.
internal class RowSwipes {
    var row by mutableStateOf<String?>(null)
        private set
    var side by mutableFloatStateOf(0f)
        private set

    fun reveal(key: String, direction: Float) {
        row = key
        side = direction
    }

    fun close() { row = null }
}

@Composable
internal fun rememberRowSwipes(scroll: LazyListState, vararg inputs: Any?): RowSwipes {
    val swipes = remember(scroll, *inputs) { RowSwipes() }
    BackHandler(swipes.row != null) { swipes.close() }
    LaunchedEffect(scroll, swipes, scroll.isScrollInProgress) {
        if (scroll.isScrollInProgress) swipes.close()
    }
    return swipes
}

internal class SwipeAction(
    val label: String, val description: String, val color: Color, val ink: Color,
    val runAction: () -> Unit, val icon: @Composable () -> Unit,
)

@Composable
internal fun removeAction(name: String, remove: () -> Unit, label: String = "Delete"): SwipeAction {
    val colors = MaterialTheme.colorScheme
    return SwipeAction(label, "$label $name", colors.error, colors.onError, remove) {
        Icon(Icons.Default.Delete, null)
    }
}

@Composable
internal fun cookAction(name: String, cook: () -> Unit, resume: Boolean = false): SwipeAction {
    val colors = MaterialTheme.colorScheme
    val label = if (resume) "Resume" else "Cook"
    return SwipeAction(label, "$label $name", colors.primary, colors.onPrimary, cook) {
        Icon(painterResource(R.drawable.cook), null)
    }
}

@Composable
internal fun shoppingAction(label: String, description: String, shop: () -> Unit): SwipeAction {
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    return SwipeAction(label, description, if (dark) Color(0xFF9CCAFF) else Color(0xFF155B9A),
        if (dark) Color.Black else Color.White, shop) { Icon(painterResource(R.drawable.shopping), null) }
}

@Composable
internal fun RowScope.SwipeRecipeSummary(recipe: Recipe?, title: String, detail: String?, showIcon: Boolean,
                                         note: String = "") {
    if (showIcon && recipe != null) RecipeImage(recipe, Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)), 200)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.bodySmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// Actions are ordered from the outside edge inward. Only the first one
// can run on a full swipe. A partial swipe always waits for a tap.
@Composable
internal fun SwipeActions(
    swipes: RowSwipes, key: String, name: String, enabled: Boolean,
    trailing: List<SwipeAction>, leading: List<SwipeAction> = emptyList(),
    shape: Shape = RoundedCornerShape(20.dp),
    summaryContent: @Composable RowScope.(showIcon: Boolean) -> Unit,
    content: @Composable () -> Unit,
) {
    if (!enabled || leading.isEmpty() && trailing.isEmpty()) {
        // During selection or in paired pantry cells, a drag should
        // neither select nor open an editor.
        Box(Modifier.pointerInput(Unit) {
            detectHorizontalDragGestures { change, _ -> change.consume() }
        }) { content() }
        return
    }
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    var width by remember { mutableIntStateOf(0) }
    val count = maxOf(leading.size, trailing.size)
    val buttonWidth = minOf(with(LocalDensity.current) { (if (count == 1) 88.dp else 72.dp).toPx() },
        width * .65f / count)
    fun reveal(side: Float) = buttonWidth * if (side > 0) leading.size else trailing.size
    val open = swipes.row == key
    val latestLeading by rememberUpdatedState(leading)
    val latestTrailing by rememberUpdatedState(trailing)
    var drag by remember(swipes, key, direction, width, leading.size, trailing.size) { mutableStateOf<Float?>(null) }
    val distance by animateFloatAsState(drag ?: if (open) reveal(swipes.side) * swipes.side else 0f,
        if (drag == null) tween(155) else snap(), label = "Row actions")
    val threshold = width * .72f
    val full = drag != null && abs(distance) >= threshold
    val summary = open && drag == null
    Box(Modifier.fillMaxWidth().clip(shape).onSizeChanged { width = it.width }
        .pointerInput(swipes, key, width, direction, buttonWidth, leading.size, trailing.size) {
            var start = 0f
            detectHorizontalDragGestures(
                onDragStart = {
                    start = if (swipes.row == key) reveal(swipes.side) * swipes.side else 0f
                    if (start == 0f) swipes.close()
                    drag = start
                },
                onHorizontalDrag = { change, dx ->
                    change.consume()
                    drag = ((drag ?: 0f) + dx * direction).coerceIn(
                        if (trailing.isEmpty()) 0f else -width.toFloat(),
                        if (leading.isEmpty()) 0f else width.toFloat())
                },
                onDragCancel = { drag = null; swipes.close() },
                onDragEnd = {
                    val end = drag ?: 0f
                    drag = null
                    swipes.close()
                    // A canceled gesture, a flick or closing an already revealed
                    // row must never turn into an accidental deletion.
                    when {
                        start != 0f -> if (end * sign(start) > abs(start) * .65f) swipes.reveal(key, sign(start))
                        abs(end) >= threshold && threshold > 0 ->
                            (if (end < 0) latestTrailing else latestLeading).firstOrNull()?.runAction?.invoke()
                        abs(end) >= minOf(48.dp.toPx(), width * .2f) -> swipes.reveal(key, sign(end))
                    }
                },
            )
        }) {
        val startSide = distance > 0
        val actions = if (startSide) leading else trailing
        if (distance != 0f && actions.isNotEmpty()) {
            val active = summary && startSide == (swipes.side > 0)
            val visible = if (full) actions.take(1) else actions
            val actionWidth = with(LocalDensity.current) { (buttonWidth * visible.size).toDp() }
            Box(Modifier.matchParentSize().background(visible.last().color),
                contentAlignment = if (startSide) Alignment.CenterStart else Alignment.CenterEnd) {
                Row(Modifier.fillMaxHeight().width(actionWidth)) {
                    for (action in if (startSide) visible else visible.asReversed()) {
                        SwipeChoice(action, active) {
                            if (swipes.row == key && startSide == (swipes.side > 0)) {
                                swipes.close()
                                action.runAction()
                            }
                        }
                    }
                }
            }
        }
        // Keep the original height during a reveal. On release the remaining
        // space shows the row title without clipping the name offscreen.
        // Measure the original row but don't place its touch targets over
        // the exposed actions while the summary is showing.
        Box(Modifier.layout { measurable, constraints ->
            val child = measurable.measure(constraints)
            layout(child.width, child.height) {
                if (!summary) child.placeRelative(distance.roundToInt(), 0)
            }
        }) { content() }
        if (summary) {
            val inset = with(LocalDensity.current) { reveal(swipes.side).toDp() }
            val start = swipes.side > 0
            Surface(onClick = swipes::close, shape = shape,
                modifier = Modifier.matchParentSize().padding(start = if (start) inset else 0.dp,
                    end = if (start) 0.dp else inset).semantics {
                        contentDescription = "Close actions for $name"
                    }) {
                Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val available = with(LocalDensity.current) { width.toDp() } - inset
                    summaryContent(!largeText() && available >= 180.dp)
                }
            }
        }
    }
}

@Composable
private fun RowScope.SwipeChoice(action: SwipeAction, enabled: Boolean, click: () -> Unit) {
    Surface(onClick = click, enabled = enabled, color = action.color, contentColor = action.ink,
        modifier = Modifier.weight(1f).fillMaxHeight().semantics { contentDescription = action.description }) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            action.icon()
            if (!largeText()) Text(action.label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}
