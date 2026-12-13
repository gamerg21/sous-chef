package com.georgevina.souschef

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.window.layout.FoldingFeature

@Composable
internal fun glanceLayout(pantry: Boolean = false, fold: FoldingFeature? = separatingFold()): CookLayout {
    val across = fold?.orientation == FoldingFeature.Orientation.HORIZONTAL
    val width = LocalWindowInfo.current.containerSize.width / LocalDensity.current.density
    // Keep the insights sheet available instead of squeezing two large-text panes.
    val readableWidth = width / LocalDensity.current.fontScale.coerceAtLeast(1f)
    return cookLayout(readableWidth, across && (!pantry || fold?.state == FoldingFeature.State.HALF_OPENED))
}

@Composable
internal fun GlancePanes(layout: CookLayout, show: Boolean, close: () -> Unit,
                         insights: @Composable () -> Unit, main: @Composable () -> Unit) {
    LaunchedEffect(layout) { if (layout != CookLayout.Single && show) close() }
    when (layout) {
        CookLayout.Beside -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Box(Modifier.weight(1f)) { insights() }
            Box(Modifier.weight(1.15f)) { main() }
        }
        CookLayout.Stacked -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.weight(1f)) { insights() }
            Box(Modifier.weight(1f)) { main() }
        }
        CookLayout.Single -> {
            main()
            if (show) {
                // A dialog has a separate Compose root. Keep the same text
                // scale that selected this layout in the kitchen.
                val density = LocalDensity.current
                Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                    CompositionLocalProvider(LocalDensity provides density) {
                        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                            Box(Modifier.safeDrawingPadding().padding(horizontal = 20.dp)) { insights() }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun GlanceCards(layout: CookLayout, close: () -> Unit, scroll: ScrollState = rememberScrollState(),
                         top: (@Composable () -> Unit)? = null,
                         first: @Composable ColumnScope.() -> Unit, second: @Composable ColumnScope.() -> Unit) {
    val gap = Arrangement.spacedBy(12.dp)
    Column(Modifier.fillMaxSize(), verticalArrangement = gap) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { SectionTitle("At a glance") }
            if (layout == CookLayout.Single) TextButton(close) { Text("Done") }
        }
        Column(Modifier.verticalScroll(scroll).padding(bottom = 32.dp), verticalArrangement = gap) {
            top?.invoke()
            if (layout == CookLayout.Stacked && LocalDensity.current.fontScale < 1.3f) {
                Row(horizontalArrangement = gap) {
                    Column(Modifier.weight(1f), verticalArrangement = gap, content = first)
                    Column(Modifier.weight(1f), verticalArrangement = gap, content = second)
                }
            } else {
                first()
                second()
            }
        }
    }
}

@Composable
internal fun InsightCard(modifier: Modifier = Modifier, selected: Boolean = false,
                         action: (() -> Unit)? = null, actionLabel: String? = null,
                         tint: Color = MaterialTheme.colorScheme.primary, content: @Composable ColumnScope.() -> Unit) {
    val interactive = if (action == null) Modifier else Modifier
        .semantics { this.selected = selected }.clickable(role = Role.Button, onClickLabel = actionLabel, onClick = action)
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp),
        border = if (selected) BorderStroke(2.dp, tint) else null) {
        Column(interactive.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
internal fun InsightHeading(label: String, icon: @Composable () -> Unit) {
    Row(Modifier.semantics { heading() },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.primary) {
            Box(Modifier.sizeIn(minWidth = 20.dp, minHeight = 20.dp), contentAlignment = Alignment.Center) { icon() }
        }
        Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InsightNumber(value: Int, caption: String, group: Boolean = true) {
    FlowRow(Modifier.semantics(mergeDescendants = group) {}, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(value.toString(), Modifier.alignByBaseline(), style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        Text(caption, Modifier.alignByBaseline(), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
internal fun AmountCheckNotice(count: Int) {
    if (count > 0) Text(if (count == 1) "Check amounts for 1 recipe." else "Check amounts for $count recipes.",
        style = MaterialTheme.typography.labelLarge, color = insightOrange())
}

@Composable
internal fun Metric(number: Int, title: String, color: Color = MaterialTheme.colorScheme.primary) {
    Column {
        Text(number.toString(), style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold, color = color)
        Text(title, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
internal fun Segments(values: List<Pair<Int, Color>>) {
    Row(Modifier.fillMaxWidth().height(11.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        values.forEach { (size, color) ->
            if (size > 0) Spacer(Modifier.weight(size.toFloat()).fillMaxHeight().background(color, CircleShape))
        }
    }
}

@Composable
internal fun TilePair(first: @Composable (Modifier, Dp) -> Unit, second: @Composable (Modifier, Dp) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 14.dp
        val minimum = 130.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val width = maxWidth
        val half = (width - gap) / 2
        if (half < minimum) {
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                first(Modifier.fillMaxWidth(), width)
                second(Modifier.fillMaxWidth(), width)
            }
        } else Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
            val cell = Modifier.weight(1f).fillMaxHeight()
            first(cell, half)
            second(cell, half)
        }
    }
}

@Composable
internal fun InsightTile(modifier: Modifier, width: Dp, number: Int, caption: String, tint: Color,
                         active: Boolean = false, action: (() -> Unit)? = null, actionLabel: String? = null,
                         checks: Int = 0, icon: @Composable (Modifier) -> Unit) {
    val ink = if (!active) tint else if (tint.luminance() > .18f) Color.Black else Color.White
    InsightCard(modifier, active, action, actionLabel, tint) {
        // Decide before measuring the equal-height pair. A wrapping row can
        // otherwise report only the icon's intrinsic height and lose its text.
        val narrow = width < 180.dp
        @Composable fun badge() {
            CompositionLocalProvider(LocalContentColor provides ink) {
                Box(Modifier.size(if (narrow) 34.dp else 44.dp)
                    .background(if (active) tint else tint.copy(alpha = .14f), RoundedCornerShape(11.dp)),
                    contentAlignment = Alignment.Center) {
                    icon(Modifier.size(21.dp))
                }
            }
        }
        @Composable fun metric() {
            Column {
                Text(number.toString(), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(caption, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (narrow) {
            badge()
            metric()
        } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            badge()
            metric()
        }
        AmountCheckNotice(checks)
    }
}

@Composable
internal fun RecipeThumbnail(recipe: Recipe) {
    RecipeImage(recipe, Modifier.size(40.dp).clip(CircleShape).clearAndSetSemantics {}, 160)
}

@Composable
internal fun insightOrange() =
    if (androidx.compose.foundation.isSystemInDarkTheme()) Color(0xFFFFBB65) else Color(0xFF994900)
