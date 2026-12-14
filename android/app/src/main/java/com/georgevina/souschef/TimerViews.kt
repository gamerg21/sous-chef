package com.georgevina.souschef

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

internal val LocalTimerNow = staticCompositionLocalOf<() -> Long> { System::currentTimeMillis }

// Recipe details can show a resume bar inside a dialog while the tab bar
// is still composed. Both use the same clock, including across the dialog.
private val LocalCookClock = staticCompositionLocalOf<State<Long>?> { null }

@Composable
internal fun cookClock(timers: List<CookTimer>): State<Long> =
    LocalCookClock.current ?: timerClock(timers)

// The wall clock is authoritative. There is no background polling loop.
@Composable
private fun timerClock(timers: List<CookTimer>, onFinish: (List<CookTimer>) -> Unit = {}): State<Long> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val finished by rememberUpdatedState(onFinish)
    val now = LocalTimerNow.current
    return produceState(now(), timers, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var previous = now()
            while (true) {
                value = now()
                val due = timers.filter { it.ends > previous && it.ends <= value }
                if (due.isNotEmpty()) finished(due)
                previous = value
                val wait = timers.filter { it.ends > previous }.minOfOrNull { (it.ends - previous - 1) % 1000 + 1 }
                    ?: break
                delay(wait.coerceAtLeast(16L))
            }
        }
    }
}

// One foreground clock survives navigation between Cook, the resume bar
// and full-screen editors. Only the visible clocks read its value per tick.
@Composable
internal fun CookTimerHost(kitchen: Kitchen, state: KitchenState, content: @Composable () -> Unit) {
    val session = state.session
    val timers = session?.timers.orEmpty()
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var notice by remember(state.selected, session?.recipeId, session?.showing) {
        mutableStateOf(emptyList<CookTimer>())
    }
    val clock = timerClock(timers) { due ->
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        kitchen.refreshTimers()
        // Cook already marks completed timers inline. Elsewhere let Android
        // deliver its own alert when possible, avoiding a second banner.
        if (session?.showing == false && !state.error && !context.alertAccess().canFinish) {
            notice = (notice + due).distinctBy { it.id }
        }
    }
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalCookClock provides clock, content = content)
        if (notice.isNotEmpty() && session != null) {
            val title = state.recipes.firstOrNull { it.id == session.recipeId }?.title
            val due = timers.filter { timer -> notice.any { it.id == timer.id && it.ends == timer.ends } }
            if (due.isEmpty() || title == null || state.error) {
                LaunchedEffect(Unit) { notice = emptyList() }
            } else {
                val label = if (due.size == 1) "${timers.displayLabels().getValue(due.single().id)} done"
                    else "${due.size} timers done"
                val timeout = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
                    8_000L, containsText = true, containsControls = true) ?: 8_000L
                LaunchedEffect(notice, timeout) {
                    delay(timeout)
                    notice = emptyList()
                }
                LifecycleStartEffect(Unit) { onStopOrDispose { notice = emptyList() } }
                TimerBanner(label, title, !state.busy, Modifier.align(Alignment.BottomCenter),
                    dismiss = { notice = emptyList() },
                    open = { kitchen.session(session.copy(showing = true), state) })
            }
        }
    }
}

@Composable
internal fun TimerBanner(label: String, recipe: String, enabled: Boolean, modifier: Modifier = Modifier,
                         dismiss: () -> Unit, open: () -> Unit) {
    Surface(modifier.safeDrawingPadding().widthIn(max = 520.dp).padding(12.dp),
        shape = MaterialTheme.shapes.large, shadowElevation = 6.dp,
        color = MaterialTheme.colorScheme.primaryContainer) {
        TrailingDetailRow(Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            minimumLeadingWidth = 148.dp, leading = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(painterResource(R.drawable.timer), null, Modifier.size(24.dp))
                    Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                        Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(recipe, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }, trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(open, enabled = enabled) { Text("Open Cook") }
                    IconButton(dismiss) { Icon(Icons.Default.Close, "Dismiss timer alert") }
                }
            })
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
    val now by cookClock(session.timers)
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
            val showIcons = !largeText()
            if (showIcons) Icon(painterResource(R.drawable.cook), null, Modifier.size(22.dp))
            Column(Modifier.weight(1f)) {
                Text(recipe.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(when (state.serverCook) {
                    ServerCookState.Unconfirmed -> "Resume to check the server result"
                    ServerCookState.Refreshing -> "Resume to refresh the pantry"
                    ServerCookState.None -> "Resume · " + session.place(recipe.steps.size)
                }, style = MaterialTheme.typography.bodySmall)
            }
            if (next != null) Column(horizontalAlignment = Alignment.End) {
                if (next.ends > now) {
                    val remaining = next.remaining(now)
                    val name = remember(session.timers, next.id) { session.timers.displayLabels().getValue(next.id) }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (showIcons) Icon(painterResource(R.drawable.timer), null, Modifier.size(18.dp))
                        Text(CookTimer.clock(remaining), Modifier.clearAndSetSemantics {
                            text = AnnotatedString("$name timer, ${timerLength(remaining)} left")
                        }, fontWeight = FontWeight.Bold)
                    }
                }
                if (done > 0) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (showIcons) Icon(Icons.Default.Notifications, null, Modifier.size(18.dp))
                    Text("$done done", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
            if (canStop) IconButton({ end = true }, enabled = !state.busy) { Icon(Icons.Default.Close, "Stop cooking") }
        }
    }
}
