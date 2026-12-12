package com.georgevina.souschef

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
internal fun IdeaInput(selected: String, request: String, working: Boolean,
                       update: (String) -> Unit, report: (String) -> Unit) {
    fun change(value: String) {
        if (value.length <= IDEA_LIMIT) update(value) else report("Use up to 1,000 characters.")
    }
    OutlinedTextField(request, ::change, Modifier.fillMaxWidth(), enabled = !working, minLines = 2, maxLines = 4,
        label = { Text("Anything in mind?") }, placeholder = { Text("A quick vegetarian dinner") },
        supportingText = { Text("${request.length} / $IDEA_LIMIT") }, shape = MaterialTheme.shapes.large)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (option in listOf("Quick weeknight", "Vegetarian", "High protein", "Comfort food", "Kid friendly")) {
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
internal fun IntelligenceSettings(kitchen: Kitchen, state: KitchenState, connect: () -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SectionTitle("Recipe ideas")
        if (state.serverName == null) {
            Text("Connect a companion server to request drafts from its AI provider. Your local and iCloud kitchens stay separate.")
        } else {
            IdeaProvider(kitchen, state, false, {}, {})
            Text("Choose a provider and model in Integrations on the server. Open Cook → Suggest a recipe to request a draft.")
        }
        OutlinedButton(connect, Modifier.fillMaxWidth()) { Text("Companion server") }
        BarcodeLookups()
        SectionTitle("On this device")
        Text("Matching saved recipes, sorting groceries and reading pasted recipe text work offline. These features use kitchen rules and don’t contact an AI provider.")
    }
}
