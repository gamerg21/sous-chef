package com.georgevina.souschef

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun Place.glanceColor() = when (this) {
    Place.Pantry -> insightOrange()
    Place.Fridge -> MaterialTheme.colorScheme.primary
    Place.Freezer -> if (androidx.compose.foundation.isSystemInDarkTheme()) Color(0xFF82C6FF) else Color(0xFF23669B)
}

@Composable
internal fun PantryLocations(stats: PantryStats, place: Place?, onCard: Boolean, filter: (Place?, Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    @Composable fun location(where: Place, modifier: Modifier) {
        val active = place == where
        val tint = where.glanceColor()
        val count = stats.locations.getValue(where)
        Surface(selected = active, onClick = { filter(where.takeUnless { active }, false) },
            modifier = modifier.heightIn(min = 52.dp), shape = RoundedCornerShape(14.dp),
            border = if (active) BorderStroke(1.5.dp, tint) else null,
            color = if (active) tint.copy(alpha = .16f) else if (onCard) colors.background else colors.surface) {
            Row(Modifier.clearAndSetSemantics { text = AnnotatedString("$where · $count") }
                .padding(horizontal = 9.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Icon(painterResource(where.symbol), null, Modifier.size(20.dp), tint)
                Column {
                    Text("$count", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text(where.name, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = Arrangement.spacedBy(8.dp)
        if (maxWidth < 90.dp * LocalDensity.current.fontScale.coerceAtLeast(1f) * 3 + 16.dp) {
            Column(verticalArrangement = gap) { Place.entries.forEach { location(it, Modifier.fillMaxWidth()) } }
        } else Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = gap) {
            Place.entries.forEach { location(it, Modifier.weight(1f).fillMaxHeight()) }
        }
    }
}

// The list and the full panel use the entire pantry for their numbers,
// independent of the current search or location filter.
@Composable
internal fun PantryGlanceStrip(stats: PantryStats, place: Place?, soon: Boolean, filter: (Place?, Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val orange = insightOrange()
    val share = stats.freshPercent
    val gap = 10.dp
    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val min = 120.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val columns = when {
                maxWidth >= min * 4 + gap * 3 -> 4
                maxWidth >= min * 2 + gap -> 2
                else -> 1
            }
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                for (start in 0 until 4 step columns) {
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        val tile = Modifier.weight(1f).fillMaxHeight()
                        for (index in start until start + columns) when (index) {
                            0 -> CompactTile(tile, "glanceStock", R.drawable.food_basket, colors.primary,
                                stats.total.toString(), "in stock")
                            1 -> CompactTile(tile, "glanceSoon", if (stats.expiring.isEmpty()) R.drawable.food_leaf else R.drawable.food_clock,
                                if (stats.expiring.isEmpty() && !soon) colors.primary else orange,
                                stats.expiring.size.toString(), "to use soon", soon) { filter(null, !soon) }
                            2 -> CompactTile(tile, "glanceReady", R.drawable.cook, colors.primary, stats.ready.toString(),
                                if (stats.ready == 1) "recipe ready" else "recipes ready")
                            3 -> if (share == null) CompactTile(tile, "glanceFresh", R.drawable.food_clock, colors.onSurfaceVariant,
                                stats.undated.toString(), "without a date")
                            else CompactTile(tile, "glanceFresh", R.drawable.food_leaf,
                                if (share >= 50) colors.primary else orange, "$share%", "fresh")
                        }
                    }
                }
            }
        }
        AmountCheckNotice(stats.readyWithChecks)
        PantryLocations(stats, place, false, filter)
        if (soon || place != null) {
            TrailingDetailRow(minimumLeadingWidth = 190.dp, leading = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(painterResource(place?.symbol ?: R.drawable.food_clock), null, Modifier.size(18.dp),
                        tint = place?.glanceColor() ?: orange)
                    Text(if (soon) "Showing what to use soon" else "Showing $place", style = MaterialTheme.typography.titleSmall)
                }
            }, trailing = {
                TextButton({ filter(null, false) }) { Text("Show all") }
            })
        }
    }
}

@Composable
private fun CompactTile(modifier: Modifier, tag: String, icon: Int, tint: Color, number: String, label: String,
                        active: Boolean = false, action: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(18.dp)
    val tile = modifier.testTag(tag).semantics(mergeDescendants = true) {}
    @Composable fun content() {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Icon(painterResource(icon), null, Modifier.size(28.dp)
                    .background(tint.copy(alpha = .14f), RoundedCornerShape(8.dp)).padding(5.dp), tint)
                Text(number, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
            Text(label, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
        }
    }
    if (action == null) Surface(tile, shape = shape) { content() }
    else Surface(selected = active, onClick = action, modifier = tile, shape = shape,
        border = if (active) BorderStroke(2.dp, tint) else null) { content() }
}
