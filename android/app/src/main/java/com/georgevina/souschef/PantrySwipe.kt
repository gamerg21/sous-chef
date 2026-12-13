package com.georgevina.souschef

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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

// The preview and storage section may both show the same lot. Only one
// appearance owns the buttons, even when both rows are on screen.
internal class PantrySwipes {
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
internal fun PantrySwipe(
    swipes: PantrySwipes, key: String, food: Food, step: String, enabled: Boolean,
    use: () -> Unit, add: () -> Unit, toList: () -> Unit, remove: () -> Unit,
    content: @Composable () -> Unit,
) {
    if (!enabled) {
        // Consume a horizontal drag on a wide, paired cell so its nested
        // click targets cannot mistake a swipe for an edit or a menu tap.
        Box(Modifier.pointerInput(Unit) {
            detectHorizontalDragGestures { change, _ -> change.consume() }
        }) { content() }
        return
    }
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    var width by remember { mutableIntStateOf(0) }
    val buttonWidth = minOf(with(LocalDensity.current) { 72.dp.toPx() }, width * .325f)
    fun reveal(side: Float) = buttonWidth * if (food.out && side > 0) 1 else 2
    val open = swipes.row == key
    val latestUse by rememberUpdatedState(use)
    val latestAdd by rememberUpdatedState(add)
    val latestRemove by rememberUpdatedState(remove)
    var drag by remember(swipes, food, direction, width) { mutableStateOf<Float?>(null) }
    val distance by animateFloatAsState(drag ?: if (open) reveal(swipes.side) * swipes.side else 0f,
        if (drag == null) tween(155) else snap(), label = "Pantry actions")
    val threshold = width * .72f
    val leading = distance > 0
    val full = drag != null && abs(distance) >= threshold
    val colors = MaterialTheme.colorScheme
    val summary = open && drag == null
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val listColor = if (dark) Color(0xFF9CCAFF) else Color(0xFF155B9A)
    val actionInk = if (dark) Color.Black else Color.White
    val primary = when {
        !leading -> colors.error
        food.out -> colors.primary
        else -> insightOrange()
    }
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).onSizeChanged { width = it.width }
        .pointerInput(swipes, food, width, direction, buttonWidth) {
            var start = 0f
            detectHorizontalDragGestures(
                onDragStart = {
                    start = if (swipes.row == key) reveal(swipes.side) * swipes.side else 0f
                    if (start == 0f) swipes.close()
                    drag = start
                },
                onHorizontalDrag = { change, dx ->
                    change.consume()
                    drag = ((drag ?: 0f) + dx * direction).coerceIn(-width.toFloat(), width.toFloat())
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
                        abs(end) >= threshold && threshold > 0 -> when {
                            end < 0 -> latestRemove()
                            food.out -> latestAdd()
                            else -> latestUse()
                        }
                        abs(end) >= minOf(48.dp.toPx(), width * .2f) -> swipes.reveal(key, sign(end))
                    }
                },
            )
        }) {
        if (distance != 0f) {
            val active = open && drag == null && leading == (swipes.side > 0)
            val one = full || leading && food.out
            val actionWidth = with(LocalDensity.current) { buttonWidth.toDp() }
            val behind = when {
                one -> primary
                leading -> colors.primary
                else -> listColor
            }
            Box(Modifier.matchParentSize().background(behind),
                contentAlignment = if (leading) Alignment.CenterStart else Alignment.CenterEnd) {
                Row(Modifier.fillMaxHeight().width(if (one) actionWidth else actionWidth * 2)) {
                    fun act(action: () -> Unit) {
                        if (swipes.row != key) return
                        swipes.close()
                        action()
                    }
                    if (!leading && !one) SwipeChoice("To list", "Add ${food.name} to shopping list",
                        listColor, actionInk, active, { act(toList) }) {
                        Icon(painterResource(R.drawable.shopping), null)
                    }
                    if (!leading) SwipeChoice("Delete", "Delete ${food.name}", colors.error, colors.onError,
                        active, { act(remove) }) { Icon(Icons.Default.Delete, null) }
                    if (leading && !food.out) SwipeChoice("Use", "Use $step ${food.unit} of ${food.name}",
                        primary, actionInk, active, { act(use) }) {
                        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                            Box(Modifier.size(15.dp, 2.dp).background(LocalContentColor.current))
                        }
                    }
                    if (leading && (!one || food.out)) SwipeChoice("Add", "Add $step ${food.unit} to ${food.name}",
                        colors.primary, colors.onPrimary, active, { act(add) }) { Icon(Icons.Default.Add, null) }
                }
            }
        }
        // Keep the original height during a reveal. On release the remaining
        // space shows the lot and amount without clipping the name offscreen.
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
            Surface(onClick = swipes::close, shape = RoundedCornerShape(20.dp),
                modifier = Modifier.matchParentSize().padding(start = if (start) inset else 0.dp,
                    end = if (start) 0.dp else inset).semantics {
                        contentDescription = "Close actions for ${food.name}"
                    }) {
                Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!largeText() && width - reveal(swipes.side) >= with(LocalDensity.current) { 180.dp.toPx() }) {
                        Icon(painterResource(food.pantrySymbol()), null, tint = colors.primary)
                    }
                    Column {
                        Text(food.name, style = MaterialTheme.typography.titleSmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (food.out) "Out" else food.amount, color = colors.primary,
                            style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.SwipeChoice(label: String, description: String, color: Color, ink: Color,
                                enabled: Boolean, click: () -> Unit, icon: @Composable () -> Unit) {
    Surface(onClick = click, enabled = enabled, color = color, contentColor = ink,
        modifier = Modifier.weight(1f).fillMaxHeight().semantics { contentDescription = description }) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            icon()
            if (!largeText()) Text(label, style = MaterialTheme.typography.labelMedium)
        }
    }
}
