package com.georgevina.souschef

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.ui.res.painterResource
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
internal fun timerClock(timers: List<CookTimer>, kitchen: Kitchen): State<Long> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val haptic = LocalHapticFeedback.current
    return produceState(System.currentTimeMillis(), timers, lifecycle) {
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
}

@Composable
internal fun TimerStrip(session: CookSession, kitchen: Kitchen, busy: Boolean, clock: State<Long>, board: Boolean = false,
                        showOptions: Boolean = true) {
    if (session.timers.isEmpty()) return
    val now by clock
    val labels = remember(session.timers) { session.timers.displayLabels() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (board) {
            for (timer in session.timers.ordered(now)) {
                val left = timer.remaining(now)
                Surface(shape = MaterialTheme.shapes.large, color = if (left > 0)
                    MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer) {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(labels.getValue(timer.id), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                            IconButton({ kitchen.progress(session, session.copy(timers = session.timers - timer)) }, enabled = !busy) {
                                Icon(Icons.Default.Close, "Remove " + labels.getValue(timer.id) + " timer")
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
                            Text(labels.getValue(timer.id) + " · " + if (done) "Done" else CookTimer.clock(left),
                                Modifier.padding(start = 14.dp).semantics { if (done) liveRegion = LiveRegionMode.Polite },
                                fontWeight = FontWeight.SemiBold)
                            IconButton({ kitchen.progress(session, session.copy(timers = session.timers - timer)) }, enabled = !busy) {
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
private fun InlineTimer(timer: CookTimer, clock: State<Long>, name: String = timer.label) {
    val left = timer.remaining(clock.value)
    Surface(shape = MaterialTheme.shapes.extraLarge, color = if (left > 0)
        MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.timer), null, Modifier.size(20.dp))
            Text(if (left > 0) "$name running · ${CookTimer.clock(left)}" else "$name done",
                fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun StepTimers(session: CookSession, step: Int, text: String, kitchen: Kitchen, busy: Boolean,
                        clock: State<Long>) {
    var custom by rememberSaveable { mutableStateOf(false) }
    val label = "Step $step"
    val durations = remember(text) { CookTimer.durations(text) }
    val compact = durations.isNotEmpty() && !largeText()
    durations.forEachIndexed { index, seconds ->
        val timer = session.timers.find { it.label == label && it.seconds == seconds && it.customStep == null }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f, fill = false)) {
                if (timer != null) InlineTimer(timer, clock, "Timer")
                else OutlinedButton({ kitchen.progress(session, session.add(CookTimer(label, seconds))) }, enabled = !busy) {
                    Text("Start ${CookTimer.describe(seconds)} timer")
                }
            }
            if (compact && index == durations.lastIndex) {
                OutlinedIconButton({ custom = true }, enabled = !busy) { Icon(Icons.Default.Add, "Add a custom timer") }
            }
        }
    }
    for (timer in session.timers) {
        if (timer.customStep == step - 1) InlineTimer(timer, clock)
        // An edit can change or remove a suggested time while the original
        // countdown is running. It still belongs to this step.
        if (timer.customStep == null && timer.label == label && timer.seconds !in durations) {
            InlineTimer(timer, clock, "Earlier ${CookTimer.describe(timer.seconds)} timer")
        }
    }
    if (!compact) TextButton({ custom = true }, enabled = !busy) { Text("Add a custom timer") }
    if (custom) CustomTimer(step, { custom = false }) {
        custom = false
        kitchen.progress(session, session.add(it))
    }
}

@Composable
internal fun ResumeBar(state: KitchenState, kitchen: Kitchen) {
    val session = state.session?.takeIf { !it.showing } ?: return
    val recipe = state.recipes.firstOrNull { it.id == session.recipeId } ?: return
    val canStop = state.serverCook == ServerCookState.None
    var end by remember(state.selected, session, canStop) { mutableStateOf(false) }
    val now by timerClock(session.timers, kitchen)
    val next = session.timers.ordered(now).firstOrNull()
    val done = session.timers.count { it.ends <= now }
    if (end) ConfirmCookExit(session, recipe.title, null, null, !state.busy && canStop, { end = false }) {
        end = false
        kitchen.session(null, state)
    }
    Surface(onClick = { kitchen.session(session.copy(showing = true), state) }, enabled = !state.busy,
        color = MaterialTheme.colorScheme.primaryContainer) {
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(recipe.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(when (state.serverCook) {
                    ServerCookState.Unconfirmed -> "Resume to check the server result"
                    ServerCookState.Refreshing -> "Resume to refresh the pantry"
                    ServerCookState.None -> "Resume · " + session.place(recipe.steps.size)
                }, style = MaterialTheme.typography.bodySmall)
            }
            if (next != null) Column(horizontalAlignment = Alignment.End) {
                if (next.ends > now) Text(CookTimer.clock(next.remaining(now)), fontWeight = FontWeight.Bold)
                if (done > 0) Text("$done done", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            if (canStop) IconButton({ end = true }, enabled = !state.busy) { Icon(Icons.Default.Close, "Stop cooking") }
        }
    }
}
