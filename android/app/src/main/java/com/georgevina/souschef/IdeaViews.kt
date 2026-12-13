package com.georgevina.souschef

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun IdeaProvider(kitchen: Kitchen, state: KitchenState, working: Boolean,
                          publish: (IdeaPreview?) -> Unit, reset: () -> Unit) {
    val server by kitchen.serverStatus
    var attempt by remember { mutableIntStateOf(0) }
    var info by remember { mutableStateOf<IdeaPreview?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.selected, server.loaded, server.selected?.id, server.host, attempt) {
        publish(null)
        info = null
        message = null
        if (!server.loaded && state.serverName != null) return@LaunchedEffect
        try {
            val preview = kitchen.previewIdea(state.selected)
            info = preview
            publish(preview)
        } catch (e: Exception) { message = ideaError(e) }
    }
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val current = info
            if (current != null) {
                Text(current.home.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("${current.engine} · ${current.model}", style = MaterialTheme.typography.labelLarge)
                Text("Your server will send your request and ${current.count} in-stock pantry " +
                    (if (current.count == 1) "item" else "items") +
                    " (names, amounts and units) to ${current.engine}. Provider charges may apply.",
                    style = MaterialTheme.typography.bodyMedium)
            } else if (message != null) Text(message.orEmpty())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
            if ((current != null || message != null) && server.host != null) {
                TextButton({ reset(); publish(null); attempt++ }, enabled = !working) { Text("Refresh details") }
            }
        }
    }
}

@Composable
internal fun IdeaInput(selected: String, request: String, working: Boolean, pantry: Boolean,
                       update: (String) -> Unit, report: (String) -> Unit) {
    fun change(value: String) {
        if (value.length <= IDEA_LIMIT) update(value) else report("Use up to 1,000 characters.")
    }
    OutlinedTextField(request, ::change, Modifier.fillMaxWidth(), enabled = !working, minLines = 2, maxLines = 4,
        label = { Text(if (pantry) "Anything in mind?" else "What sounds good?") },
        placeholder = { Text(if (pantry) "A quick vegetarian dinner" else "Thai green curry or birthday cake") },
        supportingText = { Text("${request.length} / $IDEA_LIMIT") }, shape = MaterialTheme.shapes.large)
    val chips = if (pantry) listOf("Quick weeknight", "Use what expires soon", "Vegetarian",
        "High protein", "Comfort food", "Kid friendly")
    else listOf("Weeknight dinner", "Date night", "Meal prep", "Vegetarian", "Dessert", "Something new")
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (option in chips) {
            AssistChip({ change(if (request.isBlank()) option else "${request.trimEnd()}, ${option.lowercase()}") },
                { Text("+ $option") }, enabled = !working)
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SpeakInput(selected, "What would you like to cook?", !working, IDEA_LIMIT, ::change, report)
        Text("Your device’s speech service may go online.", style = MaterialTheme.typography.bodySmall)
    }
    Text("You’ll review the draft before saving. $IDEA_HINT", style = MaterialTheme.typography.bodyMedium)
}

@Composable
internal fun IntelligenceSettings(kitchen: Kitchen, state: KitchenState, scroll: ScrollState, connect: () -> Unit) {
    Column(Modifier.verticalScroll(scroll).padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SectionTitle("Recipe ideas")
        if (state.serverName == null) {
            Text("Open Cook → Suggest a recipe to draft on this device. A companion server can also suggest recipes in its own kitchen.")
        } else {
            IdeaProvider(kitchen, state, false, {}, {})
            Text("Choose a provider and model in Integrations on the server. Open Cook → Suggest a recipe to request a draft.")
        }
        OutlinedButton(connect, Modifier.fillMaxWidth()) { Text("Companion server") }
        DeviceIntelligenceSettings()
        BarcodeLookups()
    }
}

@Composable
internal fun IdeaOptions(first: String, second: String, firstSelected: Boolean, enabled: Boolean, select: (Boolean) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        for ((index, label) in listOf(first, second).withIndex()) {
            SegmentedButton(selected = firstSelected == (index == 0), onClick = { select(index == 0) },
                enabled = enabled, shape = SegmentedButtonDefaults.itemShape(index = index, count = 2)) {
                Text(label)
            }
        }
    }
}

@Composable
internal fun DeviceIdeaPanel(status: ModelStatus?, enabled: Boolean, pantry: Boolean, count: Int,
                             change: (Boolean) -> Unit, check: () -> Unit) {
    if (status == ModelStatus.Available) {
        IdeaOptions("From my pantry", "Anything", pantry, true, change)
        val context = when {
            !pantry -> "No pantry items included"
            count > IDEA_PANTRY_LIMIT -> "Using $IDEA_PANTRY_LIMIT of $count in-stock items"
            count == 1 -> "Cooking with 1 pantry item"
            else -> "Cooking with $count pantry items"
        }
        InfoPanel("Gemini Nano · On this device", context +
            if (pantry) ". Your request, food names and amounts stay on this device."
            else ". Your request stays on this device.")
    } else {
        val message = when {
            !enabled -> "Turn on Use Gemini Nano in Settings → Intelligence and Lookups."
            status == ModelStatus.Downloadable -> "Download Gemini Nano in Settings → Intelligence and Lookups."
            status == ModelStatus.Downloading -> "Android is downloading Gemini Nano."
            status == ModelStatus.Unavailable -> "This device doesn’t support Gemini Nano."
            status == ModelStatus.Retry -> "Couldn’t check Gemini Nano."
            else -> "Checking Gemini Nano…"
        }
        InfoPanel("On-device recipe ideas", message)
        if (enabled && status != null) OutlinedButton(check) { Text("Check again") }
        Text("You can still write or import recipes, or use a companion server in its own kitchen.")
    }
}

@Composable
internal fun IdeaPreviewCard(progress: IdeaProgress) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (progress.retrying) "Trying a shorter recipe" else "Drafting your recipe",
                style = MaterialTheme.typography.labelLarge)
            if (progress.title.isNotEmpty()) Text(progress.title, style = MaterialTheme.typography.titleLarge)
            if (progress.summary.isNotEmpty()) Text(progress.summary)
            for (line in progress.lines) Text("•  $line", style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}
