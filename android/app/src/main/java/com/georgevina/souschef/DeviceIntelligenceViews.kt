package com.georgevina.souschef

import android.content.Context
import androidx.core.content.edit
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.isActive

internal val LocalDeviceModel = staticCompositionLocalOf<DeviceModel> { GeminiNano }

internal fun Context.intelligenceSettings() = getSharedPreferences("device-intelligence", Context.MODE_PRIVATE)

@Composable
internal fun activeDeviceModel(): DeviceModel? {
    val prefs = LocalContext.current.intelligenceSettings()
    return if (prefs.getBoolean("enabled", true)) LocalDeviceModel.current else null
}

@Composable
internal fun DeviceIntelligenceSettings() {
    val prefs = LocalContext.current.intelligenceSettings()
    val model = LocalDeviceModel.current
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(prefs.getBoolean("enabled", true)) }
    var status by remember { mutableStateOf<ModelStatus?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var preparation by remember { mutableStateOf<Job?>(null) }
    val preparing = preparation != null
    var megabytes by remember { mutableLongStateOf(0L) }
    var waiting by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(enabled, attempt) {
        status = null
        error = null
        if (enabled) status = model.status()
    }
    LaunchedEffect(preparing, megabytes) {
        waiting = false
        if (preparing) {
            delay(30_000)
            waiting = true
        }
    }
    SectionTitle("On this device")
    Row(Modifier.fillMaxWidth().toggleable(enabled, enabled = !preparing, role = Role.Switch) {
        enabled = it
        prefs.edit { putBoolean("enabled", it) }
    }, verticalAlignment = Alignment.CenterVertically) {
        Text("Use Gemini Nano", Modifier.weight(1f))
        Switch(enabled, null, enabled = !preparing)
    }
    Text("Read recipes and labels, ask about a recipe, draft meals, sort groceries and suggest storage on this device. Recipe chat uses the open recipe and recent messages. Recipe ideas can use your request and pantry amounts. Sorting and storage use only food names. Built-in rules work without the model.")
    if (!enabled) return
    val label = when (status) {
        ModelStatus.Available -> "Ready on this device"
        ModelStatus.Downloadable -> "Download required. This may use several GB. Use Wi-Fi."
        ModelStatus.Downloading -> "Android is downloading the model."
        ModelStatus.Unavailable -> "This device doesn’t support the model."
        ModelStatus.Retry -> "Couldn’t check the device model."
        null -> "Checking availability…"
    }
    if (waiting && preparing) Text("Waiting for Android. Check Wi-Fi and available storage. You can leave and check again later.")
    Text(if (preparing && megabytes == 0L) "Waiting for model preparation…"
        else if (preparing) "Preparing model · $megabytes MB" else label,
        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (preparing || status == null) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (preparing) {
        Text("Android may continue the download if you stop waiting.", style = MaterialTheme.typography.bodySmall)
        TextButton({
            preparation?.cancel()
            preparation = null
            status = null
            attempt++
        }) { Text("Stop waiting") }
    } else if (status == ModelStatus.Downloadable) {
        OutlinedButton({
            error = null
            megabytes = 0
            preparation = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    val result = model.download { if (isActive) megabytes = it / 1_000_000 }
                    ensureActive()
                    status = result
                } catch (e: Exception) {
                    ensureActive()
                    error = modelMessage(e)
                } finally { if (isActive) preparation = null }
            }
            preparation?.start()
        }) { Text("Download model") }
    }
    if (!preparing && status != null && status != ModelStatus.Available) {
        OutlinedButton({ attempt++ }) { Text("Check again") }
    }
}

// A new food gets a low-priority suggestion. Changing its name, starting
// a refill or choosing a place disposes the old request immediately.
@Composable
internal fun suggestedStorage(name: String, eligible: Boolean): Place? {
    val model = activeDeviceModel() ?: return null
    val key = normalizeName(name)
    if (!eligible || key.length < 3) return null
    var place by remember(key, model) { mutableStateOf<Place?>(null) }
    LaunchedEffect(key, model) {
        delay(700)
        try {
            val answer = model.storage(name)
            ensureActive()
            place = answer
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Leave manual placement available. */ }
    }
    return place
}

@Composable
internal fun SortAislesDialog(selected: String, open: List<Food>, ready: Boolean,
                             apply: (AisleReview, () -> Unit, () -> Unit) -> Unit, close: () -> Unit) {
    val model = activeDeviceModel()
    var review by remember { mutableStateOf<AisleReview?>(null) }
    var excluded by remember { mutableStateOf(emptySet<String>()) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(selected, open, model) {
        review = reviewAisles(selected, open, model)
    }
    val result = review
    val changes = result?.changes.orEmpty()
    val chosen = changes.filterNot { it.item.id in excluded }
    AlertDialog(onDismissRequest = close, title = { Text("Sort into aisles") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (failed) {
                    Text("Couldn’t update these groceries. Sync your kitchen and review the current list again.")
                } else if (result == null) {
                    Text("Checking your open items on this device…")
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    result.notice?.let { Text(it) }
                    Text(if (result.usedModel) "Suggested by Gemini Nano on this device." else
                        "Built-in rules only fill empty or Other aisles.")
                    if (result.limited) Text("Suggestions use the first $MAX_AISLE_NAMES open items.")
                    if (changes.isEmpty()) Text("No aisle changes suggested.")
                    for ((row, next) in changes) {
                        val include = row.id !in excluded
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(include, role = Role.Checkbox, enabled = ready) {
                                excluded = if (it) excluded - row.id else excluded + row.id
                            }, verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(row.name, style = MaterialTheme.typography.titleSmall)
                                Text("${row.category.ifBlank { "Unassigned" }} → $next",
                                    style = MaterialTheme.typography.bodyMedium)
                            }
                            Checkbox(include, onCheckedChange = null, enabled = ready)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (failed || result != null && changes.isEmpty()) TextButton(close) { Text("Done") }
            else if (result != null) TextButton({
                apply(result.copy(changes = chosen), close) { failed = true }
            }, enabled = ready && chosen.isNotEmpty()) { Text("Apply (${chosen.size})") }
        },
        dismissButton = {
            if (!failed && (result == null || changes.isNotEmpty())) TextButton(close) { Text("Cancel") }
        })
}
