package com.georgevina.souschef

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

// The wall clock is authoritative. There is no background polling loop.
@Composable
private fun timerClock(timers: List<CookTimer>, kitchen: Kitchen): Long {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val haptic = LocalHapticFeedback.current
    val now by produceState(System.currentTimeMillis(), timers, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var previous = System.currentTimeMillis()
            while (true) {
                value = System.currentTimeMillis()
                if (timers.any { it.ends > previous && it.ends <= value }) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    kitchen.refreshTimers()
                }
                previous = value
                val wait = timers.filter { it.ends > previous }.minOfOrNull { (it.ends - previous - 1) % 1000 + 1 }
                    ?: break
                delay(wait.coerceAtLeast(16L))
            }
        }
    }
    return now
}

@Composable
internal fun TimerStrip(session: CookSession, kitchen: Kitchen, busy: Boolean, board: Boolean = false,
                        showOptions: Boolean = true) {
    if (session.timers.isEmpty()) return
    val now = timerClock(session.timers, kitchen)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (board) {
            for (timer in session.timers.ordered(now)) {
                val left = timer.remaining(now)
                Surface(shape = MaterialTheme.shapes.large, color = if (left > 0)
                    MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer) {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(timer.label, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                            IconButton({ kitchen.session(session.copy(timers = session.timers - timer)) }, enabled = !busy) {
                                Icon(Icons.Default.Close, "Remove " + timer.label + " timer")
                            }
                        }
                        Text(if (left == 0) "Done" else CookTimer.clock(left),
                            style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold)
                        LinearProgressIndicator({ 1f - left.toFloat() / timer.seconds }, Modifier.fillMaxWidth())
                    }
                }
            }
        } else Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            session.timers.ordered(now).forEach { timer ->
                key(timer.id) {
                    val left = timer.remaining(now)
                    val done = left == 0
                    Surface(shape = MaterialTheme.shapes.extraLarge,
                        color = if (done) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(timer.label + " · " + if (done) "Done" else CookTimer.clock(left),
                                Modifier.padding(start = 14.dp).semantics { if (done) liveRegion = LiveRegionMode.Polite },
                                fontWeight = FontWeight.SemiBold)
                            IconButton({ kitchen.session(session.copy(timers = session.timers - timer)) }, enabled = !busy) {
                                Icon(Icons.Default.Close, (if (done) "Dismiss " else "Cancel ") + timer.label +
                                    " " + CookTimer.describe(timer.seconds) + " timer")
                            }
                        }
                    }
                }
            }
        }
        if (showOptions && session.timers.any { it.ends > now }) AlertOptions(kitchen)
    }
}

@Composable
internal fun StepTimers(session: CookSession, step: Int, text: String, kitchen: Kitchen, busy: Boolean) {
    var custom by rememberSaveable { mutableStateOf(false) }
    val label = "Step $step"
    for (seconds in remember(text) { CookTimer.durations(text) }) {
        val active = session.timers.any { it.label == label && it.seconds == seconds && it.customStep == null }
        if (!active) OutlinedButton({
            kitchen.session(session.add(CookTimer(label, seconds)))
        }, enabled = !busy) { Text("Start ${CookTimer.describe(seconds)} timer") }
    }
    TextButton({ custom = true }, enabled = !busy) { Text("Add a custom timer") }
    if (custom) CustomTimer(step, { custom = false }) {
        custom = false
        kitchen.session(session.add(it))
    }
}

@Composable
internal fun ResumeBar(state: KitchenState, kitchen: Kitchen) {
    val session = state.session?.takeIf { !it.showing } ?: return
    val recipe = state.recipes.firstOrNull { it.id == session.recipeId } ?: return
    var end by rememberSaveable(session.recipeId) { mutableStateOf(false) }
    val now = timerClock(session.timers, kitchen)
    val next = session.timers.ordered(now).firstOrNull()
    val done = session.timers.count { it.ends <= now }
    if (end) ConfirmRemoval("Stop cooking ${recipe.title}? Your place will be cleared and all timers will stop.",
        "Stop cooking", { end = false }) {
        end = false
        kitchen.session(null)
    }
    Surface(onClick = { kitchen.session(session.copy(showing = true)) }, enabled = !state.busy,
        color = MaterialTheme.colorScheme.primaryContainer) {
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(recipe.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Resume · " + session.place(recipe.steps.size), style = MaterialTheme.typography.bodySmall)
            }
            if (next != null) Column(horizontalAlignment = Alignment.End) {
                if (next.ends > now) Text(CookTimer.clock(next.remaining(now)), fontWeight = FontWeight.Bold)
                if (done > 0) Text("$done done", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            IconButton({ end = true }, enabled = !state.busy) { Icon(Icons.Default.Close, "Stop cooking") }
        }
    }
}
