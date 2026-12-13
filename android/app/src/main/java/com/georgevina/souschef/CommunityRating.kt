package com.georgevina.souschef

import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

// Match the iOS quarter-star thresholds, including exact ties.
internal fun starFill(rating: Double, star: Int): Float = when {
    rating >= star - 0.25 -> 1f
    rating >= star - 0.75 -> 0.5f
    else -> 0f
}

@Composable
private fun RatingStar(fill: Float, modifier: Modifier) {
    val tint = if (MaterialTheme.colorScheme.surface.luminance() < 0.4f) Color(0xffffbe58) else Color(0xff975000)
    val outline = MaterialTheme.colorScheme.onSurfaceVariant
    Spacer(modifier.drawWithCache {
        val unit = size.minDimension / 24f
        val star = Path().apply {
            moveTo(12 * unit, 2 * unit)
            lineTo(15 * unit, 8.5f * unit)
            lineTo(22 * unit, 9.5f * unit)
            lineTo(17 * unit, 14.5f * unit)
            lineTo(18.2f * unit, 21.5f * unit)
            lineTo(12 * unit, 18 * unit)
            lineTo(5.8f * unit, 21.5f * unit)
            lineTo(7 * unit, 14.5f * unit)
            lineTo(2 * unit, 9.5f * unit)
            lineTo(9 * unit, 8.5f * unit)
            close()
        }
        val border = Stroke(width = unit * 1.5f, join = StrokeJoin.Round)
        onDrawBehind {
            drawPath(star, if (fill > 0f) tint else outline, style = border)
            if (fill > 0f) {
                val left = if (layoutDirection == LayoutDirection.Rtl) size.width * (1f - fill) else 0f
                clipRect(left = left, right = left + size.width * fill) { drawPath(star, tint) }
            }
        }
    })
}

@Composable
internal fun RatingStars(rating: Double) {
    Row(Modifier.clearAndSetSemantics { contentDescription = "Rated ${communityRating(rating)} out of 5" },
        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (n in 1..5) RatingStar(starFill(rating, n), Modifier.size(18.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CommunityRatingSummary(listing: Publication) {
    val score = listing.rating
    if (score == null || listing.made <= 0) {
        Text("No ratings yet", style = MaterialTheme.typography.bodyMedium)
        return
    }
    val cooks = if (listing.made == 1) "1 cook" else "${listing.made} cooks"
    val value = communityRating(score)
    FlowRow(Modifier.clearAndSetSemantics { contentDescription = "Rated $value out of 5 by $cooks" },
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.align(Alignment.CenterVertically)) { RatingStars(score) }
        Text("$value · $cooks made this", style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StarRatingPicker(stars: Int, enabled: Boolean, change: (Int) -> Unit) {
    val feedback = LocalHapticFeedback.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val value = when (stars) {
        0 -> "Not rated"
        1 -> "1 star out of 5"
        else -> "$stars stars out of 5"
    }
    fun choose(target: Int): Boolean {
        val next = target.coerceIn(1, 5)
        if (!enabled || next == stars) return false
        change(next)
        feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        return true
    }
    // One accessible range and one keyboard stop. Touch retains five targets.
    // Once rated, only the separate removal confirmation can clear a rating.
    var focused by remember { mutableStateOf(false) }
    val outline = if (focused) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.medium)
        else Modifier
    FlowRow(Modifier.fillMaxWidth().then(outline).onFocusChanged { focused = it.isFocused }.onKeyEvent { event ->
        if (!enabled || event.type != KeyEventType.KeyDown) return@onKeyEvent false
        val next = when (event.key) {
            Key.DirectionRight -> stars + if (rtl) -1 else 1
            Key.DirectionLeft -> stars + if (rtl) 1 else -1
            Key.MoveHome -> 1
            Key.MoveEnd -> 5
            else -> return@onKeyEvent false
        }
        choose(next)
    }.focusable(enabled).clearAndSetSemantics {
        contentDescription = "Your rating"
        stateDescription = value
        val minimum = if (stars == 0) 0 else 1
        progressBarRangeInfo = ProgressBarRangeInfo(stars.toFloat(), minimum.toFloat()..5f, steps = 4 - minimum)
        if (enabled) setProgress { it.isFinite() && choose(it.roundToInt()) } else disabled()
    }, horizontalArrangement = Arrangement.Center) {
        val select by rememberUpdatedState<(Int) -> Boolean>(::choose)
        for (n in 1..5) {
            val touch = if (!enabled) Modifier else Modifier.pointerInput(n) { detectTapGestures { select(n) } }
            Box(Modifier.size(48.dp).then(touch), contentAlignment = Alignment.Center) {
                RatingStar(if (stars >= n) 1f else 0f, Modifier.size(32.dp))
            }
        }
    }
}
