package com.georgevina.souschef

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun RecipeChatButton(recipe: Recipe, selected: String, compact: Boolean = false) {
    val model = activeDeviceModel() ?: return
    var available by remember(model) { mutableStateOf(false) }
    LaunchedEffect(model) { available = model.status() == ModelStatus.Available }
    if (!available) return
    // Closing the dialog, changing kitchens or replacing the recipe disposes
    // the coroutine scope and all conversation state, including partial text.
    key(selected, recipe.id, recipe.title, recipe.servings, recipe.ingredients, recipe.steps, model) {
        var open by remember { mutableStateOf(false) }
        if (compact) {
            TextButton({ open = true }, Modifier.widthIn(min = 48.dp).semantics {
                contentDescription = "Ask Sous Chef"
            }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Ask") }
        } else {
            OutlinedButton({ open = true }) { Text("Ask Sous Chef") }
        }
        if (open) Dialog({ open = false }, properties = DialogProperties(
            usePlatformDefaultWidth = false, decorFitsSystemWindows = false
        )) {
            RecipeChat(recipe, model) { open = false }
        }
    }
}

private val starters = listOf(
    "What can I use instead of an ingredient I'm missing?",
    "How do I make this ahead?",
    "How should I scale this for 8 people?"
)

@Composable
private fun RecipeChat(recipe: Recipe, model: DeviceModel, close: () -> Unit) {
    val turns = remember { mutableStateListOf<RecipeTurn>() }
    var input by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<String?>(null) }
    var partial by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val scroll = rememberLazyListState()
    fun send(text: String) {
        val question = text.trim()
        if (pending != null || question.isEmpty()) return
        pending = question
        error = null
        input = ""
        scope.launch {
            try {
                val reply = model.askRecipe(recipe, turns, question) { partial = it }
                turns.add(RecipeTurn(question, reply))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                error = modelMessage(e)
                input = question
            } finally {
                partial = ""
                pending = null
            }
        }
    }
    LaunchedEffect(turns.size, pending, partial, error) {
        if (turns.isNotEmpty() || pending != null) {
            scroll.scrollToItem(turns.size * 2 + if (pending == null) 1 else 3)
        }
    }
    Surface(Modifier.fillMaxSize()) {
        Box(contentAlignment = Alignment.TopCenter) {
            Column(Modifier.safeDrawingPadding().imePadding().widthIn(max = 680.dp).fillMaxHeight()
                .padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Ask Sous Chef", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    IconButton(close) { Icon(Icons.Default.Close, "Close chat") }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = scroll,
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item {
                        Text("Ask about ${recipe.title}", style = MaterialTheme.typography.titleMedium)
                        Text("Gemini Nano runs on this device. Check advice about food safety and allergies with a trusted source.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (turns.isEmpty() && pending == null) items(starters.size) { i ->
                        FilledTonalButton({ send(starters[i]) }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                            Text(starters[i], Modifier.fillMaxWidth())
                        }
                    }
                    items(turns.size * 2) { index ->
                        val turn = turns[index / 2]
                        val user = index % 2 == 0
                        ChatBubble(if (user) turn.question else turn.answer, user)
                    }
                    pending?.let { text ->
                        item { ChatBubble(text, true) }
                        item { ChatBubble(partial.ifBlank { "…" }, false) }
                    }
                    item { Spacer(Modifier.height(1.dp)) }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(input, { input = it.take(QUESTION_LIMIT) }, Modifier.weight(1f),
                        enabled = pending == null, maxLines = 4, label = { Text("Ask Sous Chef") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { send(input) }))
                    Button({ send(input) }, enabled = input.isNotBlank() && pending == null) { Text("Send") }
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(text: String, user: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (user) Arrangement.End else Arrangement.Start) {
        Surface(Modifier.widthIn(max = 540.dp).padding(start = if (user) 40.dp else 0.dp,
            end = if (user) 0.dp else 40.dp), shape = RoundedCornerShape(18.dp),
            color = if (user) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh) {
            Text(text, Modifier.padding(12.dp))
        }
    }
}
