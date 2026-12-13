package com.georgevina.souschef

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

@Composable
internal fun PantryInsights(stats: PantryStats, enabled: Boolean, today: LocalDate, days: Int, layout: CookLayout,
                            close: () -> Unit, place: Place?, soon: Boolean, filter: (Place?, Boolean) -> Unit,
                            edit: (Food) -> Unit, scroll: ScrollState = rememberScrollState()) {
    val colors = MaterialTheme.colorScheme
    GlanceCards(layout, close, scroll, top = {
        InsightCard {
            InsightNumber(stats.total, if (stats.total == 1) "item in stock" else "items in stock")
            Segments(Place.entries.map { where ->
                stats.locations.getValue(where) to where.glanceColor().copy(alpha = if (place == null || place == where) 1f else .3f)
            })
            PantryLocations(stats, place, true, filter)
        }
    }, first = {
        TilePair(first = { modifier, width ->
            val empty = stats.expiring.isEmpty()
            InsightTile(modifier, width, stats.expiring.size, "to use soon",
                if (empty && !soon) colors.primary else insightOrange(), soon, { filter(null, !soon) },
                if (soon) "Show all food" else "Show only food to use soon") {
                Icon(painterResource(if (empty) R.drawable.food_leaf else R.drawable.food_clock), null, it)
            }
        }, second = { modifier, width ->
            InsightTile(modifier.semantics(mergeDescendants = true) {}, width, stats.ready,
                if (stats.ready == 1) "recipe ready" else "recipes ready", colors.primary,
                checks = stats.readyWithChecks) { Icon(painterResource(R.drawable.cook), null, it) }
        })
        FreshnessCard(stats)
    }, second = {
        if (stats.expiring.isNotEmpty()) InsightCard {
            InsightHeading("Use soon") { Icon(painterResource(R.drawable.food_clock), null) }
            Column {
                stats.expiring.take(5).forEachIndexed { index, food ->
                    if (index > 0) HorizontalDivider(Modifier.padding(start = 38.dp), color = colors.outlineVariant)
                    ExpiryRow(food, today, days, enabled) { edit(food) }
                }
            }
        }
        if (stats.categories.size > 1) CategoriesCard(stats.categories)
        MonthCard(today, stats.month)
    })
}

@Composable
private fun SummaryTitle(title: String, symbol: Int, detail: String?) {
    TrailingDetailRow(minimumLeadingWidth = 132.dp, leading = {
        InsightHeading(title) { Icon(painterResource(symbol), null) }
    }, trailing = {
        if (detail != null) Text(detail, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    })
}

@Composable
private fun FreshnessCard(stats: PantryStats) {
    val colors = MaterialTheme.colorScheme
    val orange = insightOrange()
    InsightCard {
        SummaryTitle("Freshness", R.drawable.food_leaf, stats.freshPercent?.let { "$it% fresh" })
        Segments(listOf(stats.past to colors.error, stats.soon to orange, stats.fresh to colors.primary,
            stats.undated to colors.outline))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth >= 240.dp * LocalDensity.current.fontScale.coerceAtLeast(1f) + 10.dp) 2 else 1
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (start in 0 until 4 step columns) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (i in start until start + columns) {
                            val entry = Modifier.weight(1f)
                            when (i) {
                                0 -> Legend(entry, colors.error, "Past date", stats.past) { Icon(Icons.Default.Warning, null) }
                                1 -> Legend(entry, orange, "Use soon", stats.soon) { Icon(painterResource(R.drawable.food_clock), null) }
                                2 -> Legend(entry, colors.primary, "Fresh", stats.fresh) { Icon(Icons.Default.CheckCircle, null) }
                                3 -> Legend(entry, colors.onSurfaceVariant, "No date", stats.undated) { Icon(Icons.Default.DateRange, null) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Legend(modifier: Modifier, tint: Color, title: String, count: Int, icon: @Composable () -> Unit) {
    Row(modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        CompositionLocalProvider(LocalContentColor provides tint) { Box(Modifier.size(17.dp)) { icon() } }
        Text(title, Modifier.weight(1f, fill = false), color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium)
        Text(count.toString(), style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun ExpiryRow(food: Food, today: LocalDate, window: Int, enabled: Boolean, edit: () -> Unit) {
    val left = ChronoUnit.DAYS.between(today, food.expires)
    val tint = if (left < 0) MaterialTheme.colorScheme.error else insightOrange()
    val label = when {
        left < 0 -> "${-left}d ago"
        left == 0L -> "Today"
        left == 1L -> "Tomorrow"
        else -> "$left days"
    }
    Row(Modifier.fillMaxWidth().clickable(enabled, role = Role.Button, onClickLabel = "Edit food", onClick = edit)
        .heightIn(min = 52.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(progress = { daysLeftFraction(left, window) },
            modifier = Modifier.size(26.dp).clearAndSetSemantics {}, color = tint, strokeWidth = 4.dp,
            trackColor = tint.copy(alpha = .2f))
        TrailingDetailRow(leading = {
            Text(food.name, style = MaterialTheme.typography.titleSmall)
        }, trailing = {
            Text(label, style = MaterialTheme.typography.labelLarge,
                color = if (left <= 1) tint else MaterialTheme.colorScheme.onSurfaceVariant)
        })
    }
}

@Composable
private fun CategoriesCard(categories: List<Pair<String, Int>>) {
    val colors = MaterialTheme.colorScheme
    val most = categories.maxOf { it.second }
    InsightCard {
        InsightHeading("What’s in stock") { Icon(painterResource(R.drawable.glance), null) }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stacked = maxWidth < 244.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                categories.forEach { (name, count) ->
                    @Composable fun bar(modifier: Modifier) {
                        Box(modifier) {
                            Spacer(Modifier.fillMaxWidth(count.toFloat() / most).height(14.dp)
                                .background(colors.primary, RoundedCornerShape(4.dp)))
                        }
                    }
                    @Composable fun label(modifier: Modifier) {
                        Text(name, modifier, style = MaterialTheme.typography.bodySmall)
                    }
                    @Composable fun total() {
                        Text(count.toString(), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
                    }
                    val entry = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}
                    if (stacked) Column(entry, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            label(Modifier.weight(1f))
                            total()
                        }
                        bar(Modifier.fillMaxWidth())
                    } else Row(entry.heightIn(min = 22.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        label(Modifier.weight(.8f))
                        bar(Modifier.weight(1f))
                        total()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonthCard(today: LocalDate, month: MonthOutcomes) {
    val colors = MaterialTheme.colorScheme
    InsightCard {
        SummaryTitle(today.month.getDisplayName(TextStyle.FULL, Locale.getDefault()), R.drawable.glance,
            month.usedPercent?.let { "$it% used up" })
        if (month.total == 0) {
            Text("Finish or toss something and it’s counted here, so you can see how little goes to waste.",
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.CheckCircle, null, Modifier.size(18.dp), tint = colors.primary)
                    Text("${month.used} used", style = MaterialTheme.typography.titleSmall)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Delete, null, Modifier.size(18.dp), tint = colors.error)
                    Text("${month.wasted} thrown away", style = MaterialTheme.typography.titleSmall)
                }
            }
            Segments(listOf(month.used to colors.primary, month.wasted to colors.error))
        }
    }
}
