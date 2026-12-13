package com.georgevina.souschef

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.text.font.FontWeight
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

@Composable
private fun TimerDial(seconds: Int, set: (Int) -> Unit) {
    val current by rememberUpdatedState(seconds)
    val colors = MaterialTheme.colorScheme
    val fraction = if (seconds == 0) 0f else ((seconds - 1) % 3600 + 1) / 3600f
    Box(Modifier.widthIn(max = 264.dp).fillMaxWidth().aspectRatio(1f)
        .clearAndSetSemantics {
            contentDescription = "Timer length"
            stateDescription = CookTimer.clock(seconds)
            progressBarRangeInfo = ProgressBarRangeInfo(seconds.toFloat(), 0f..CookTimer.MAX_CUSTOM.toFloat())
            setProgress { value ->
                set(value.roundToInt().coerceIn(0, CookTimer.MAX_CUSTOM))
                true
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
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(CookTimer.clock(seconds), style = if (seconds >= 3600) MaterialTheme.typography.headlineSmall
                else MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text("Turn the dial", style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
internal fun CustomTimer(step: Int, close: () -> Unit, start: (CookTimer) -> Unit) {
    var seconds by rememberSaveable { mutableIntStateOf(300) }
    var name by rememberSaveable { mutableStateOf("") }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp).widthIn(max = 440.dp),
            shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Custom timer", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(close) { Text("Cancel") }
                }
                TimerDial(seconds) { seconds = it }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    for (offset in listOf(30, 60, 300, 900, 0)) {
                        TextButton({ seconds = if (offset == 0) 0 else minOf(CookTimer.MAX_CUSTOM, seconds + offset) },
                            contentPadding = PaddingValues(horizontal = 5.dp), modifier = Modifier.weight(1f)) {
                            Text(when (offset) { 0 -> "Clear"; 30 -> "+30s"; else -> "+${offset / 60}m" })
                        }
                    }
                }
                OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Timer name (optional)") }, placeholder = { Text("Step $step") })
                Button({
                    start(CookTimer(name.trim().ifEmpty { "Step $step" }, seconds,
                        customStep = step - 1, defaultLabel = name.isBlank()))
                },
                    Modifier.fillMaxWidth(), enabled = seconds > 0) {
                    Text("Start timer · " + CookTimer.clock(seconds))
                }
            }
        }
    }
}
