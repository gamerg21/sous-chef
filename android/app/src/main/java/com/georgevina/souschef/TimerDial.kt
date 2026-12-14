package com.georgevina.souschef

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// One full turn adds an hour. Crossing twelve o'clock should only count
// the small movement across the top, in either direction.
internal fun windDial(seconds: Double, previous: Double, turn: Double): Double {
    var delta = turn - previous
    if (delta > 0.5) delta -= 1.0
    if (delta < -0.5) delta += 1.0
    return (seconds + delta * 3600).coerceIn(0.0, CookTimer.MAX_CUSTOM.toDouble())
}

// Count user-visible characters, as the iOS timer does. A UTF-16 slice
// could leave a broken emoji in a saved timer or a notification.
internal fun timerName(value: String): String {
    if (value.length <= 40) return value
    val iterator = android.icu.text.BreakIterator.getCharacterInstance()
    iterator.setText(value)
    val end = iterator.next(40)
    return if (end == android.icu.text.BreakIterator.DONE) value else value.substring(0, end)
}

internal fun timerLength(seconds: Int) = buildList {
    fun unit(count: Int, name: String) {
        if (count > 0) add("$count $name" + if (count == 1) "" else "s")
    }
    unit(seconds / 3600, "hour")
    unit(seconds / 60 % 60, "minute")
    unit(seconds % 60, "second")
}.joinToString(" ")

@Composable
private fun TimerDial(seconds: Int, set: (Int) -> Unit) {
    val current by rememberUpdatedState(seconds)
    val colors = MaterialTheme.colorScheme
    val length = timerLength(seconds)
    val caption = length.ifEmpty { "Turn the dial" }
    val below = largeText() || caption.length > 20
    val fraction = if (seconds == 0) 0f else ((seconds - 1) % 3600 + 1) / 3600f
    Box(Modifier.widthIn(max = 264.dp).fillMaxWidth().aspectRatio(1f)
        .clearAndSetSemantics {
            contentDescription = "Timer length"
            stateDescription = length.ifEmpty { "Not set" }
            progressBarRangeInfo = ProgressBarRangeInfo(seconds.toFloat(), 0f..CookTimer.MAX_CUSTOM.toFloat(),
                steps = CookTimer.MAX_CUSTOM / 60 - 1)
            setProgress { value ->
                if (!value.isFinite()) return@setProgress false
                val next = value.roundToInt().coerceIn(0, CookTimer.MAX_CUSTOM)
                if (next != seconds) set(next)
                next != seconds
            }
            customActions = buildList {
                if (seconds < CookTimer.MAX_CUSTOM) add(CustomAccessibilityAction("Add one minute") {
                    set(minOf(CookTimer.MAX_CUSTOM, seconds + 60))
                    true
                })
                if (seconds > 0) add(CustomAccessibilityAction("Subtract one minute") {
                    set(maxOf(0, seconds - 60))
                    true
                })
            }
        }.pointerInput(Unit) {
            var last = 0.0
            var total = 0.0
            fun turn(position: Offset) = atan2(position.x - size.width / 2.0, size.height / 2.0 - position.y) / (2 * PI)
            detectDragGestures(onDragStart = { last = turn(it); total = current.toDouble() }) { change, _ ->
                change.consume()
                val next = turn(change.position)
                total = windDial(total, last, next)
                set((total / 60).roundToInt() * 60)
                last = next
            }
        }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(4.dp)) {
            val stroke = 18.dp.toPx()
            val radius = size.minDimension / 2 - stroke / 2
            fun point(f: Float, r: Float): Offset {
                val angle = f * PI * 2
                return center + Offset(sin(angle).toFloat(), -cos(angle).toFloat()) * r
            }
            drawCircle(if (seconds > 3600) colors.primary.copy(alpha = .35f) else colors.primaryContainer,
                radius, style = Stroke(stroke))
            drawArc(colors.primary, -90f, fraction * 360, false, Offset(stroke / 2, stroke / 2),
                Size(radius * 2, radius * 2), style = Stroke(stroke, cap = StrokeCap.Round))
            val outer = radius - stroke / 2 - 5.dp.toPx()
            repeat(60) { minute ->
                val f = minute / 60f
                val major = minute % 5 == 0
                drawLine(if (f < fraction || seconds >= 3600) colors.primary else colors.onSurface.copy(alpha = .35f),
                    point(f, outer), point(f, outer - (if (major) 10.dp else 5.dp).toPx()),
                    (if (major) 2.5.dp else 1.dp).toPx(), StrokeCap.Round)
            }
            val knob = point(fraction, radius)
            drawCircle(colors.primary, 14.dp.toPx(), knob)
            drawCircle(colors.surface, 11.dp.toPx(), knob)
            drawCircle(colors.primary, 4.dp.toPx(), knob)
        }
        Column(Modifier.fillMaxWidth(.60f), horizontalAlignment = Alignment.CenterHorizontally) {
            BasicText(CookTimer.clock(seconds), maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = 34.sp, stepSize = 1.sp),
                style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold,
                    color = colors.onSurface))
            if (!below) Text(caption, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
        }
    }
    if (below) Text(caption, Modifier.clearAndSetSemantics { testTag = "timerCaption" }, textAlign = TextAlign.Center,
        style = MaterialTheme.typography.bodyMedium)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CustomTimer(step: Int, close: () -> Unit, start: (CookTimer) -> Unit) {
    var seconds by rememberSaveable { mutableIntStateOf(300) }
    var name by rememberSaveable { mutableStateOf("") }
    val haptic = LocalHapticFeedback.current
    fun adjust(next: Int) {
        if (next != seconds) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        seconds = next
    }
    val density = LocalDensity.current
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        CompositionLocalProvider(LocalDensity provides density) {
            Surface(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp).widthIn(max = 440.dp),
                shape = MaterialTheme.shapes.extraLarge) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Custom timer", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        TextButton(close) { Text("Cancel") }
                    }
                    TimerDial(seconds, ::adjust)
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        for (offset in listOf(30, 60, 300, 900, 0)) {
                            val next = if (offset == 0) 0 else minOf(CookTimer.MAX_CUSTOM, seconds + offset)
                            TextButton({ adjust(next) }, enabled = next != seconds,
                                contentPadding = PaddingValues(horizontal = 6.dp), modifier = Modifier.widthIn(min = 48.dp)) {
                                Text(when (offset) { 0 -> "Clear"; 30 -> "+30s"; else -> "+${offset / 60}m" })
                            }
                        }
                    }
                    OutlinedTextField(name, { name = timerName(it) }, Modifier.fillMaxWidth(), singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                        label = { Text("Timer name (optional)") }, placeholder = { Text("Step $step") })
                    Button({
                        start(CookTimer(name.trim().ifEmpty { "Step $step" }, seconds,
                            customStep = step - 1, defaultLabel = name.isBlank()))
                    },
                        Modifier.fillMaxWidth(), enabled = seconds > 0) {
                        Text(if (seconds == 0) "Set a time" else "Start timer · " + CookTimer.clock(seconds),
                            textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}
