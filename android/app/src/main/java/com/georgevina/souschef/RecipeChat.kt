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
    val ask = recipeChatAction(recipe, selected) ?: return
    if (compact) {
        TextButton(ask, Modifier.widthIn(min = 48.dp).semantics {
            contentDescription = "Ask Sous Chef"
        }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Ask") }
    } else {
        OutlinedButton(ask) { Text("Ask Sous Chef") }
    }
}

// The dialog outlives the menu that launched it, but never its kitchen,
// recipe contents or model.
@Composable
internal fun recipeChatAction(recipe: Recipe, selected: String): (() -> Unit)? {
    val model = activeDeviceModel() ?: return null
    var available by remember(model) { mutableStateOf(false) }
    LaunchedEffect(model) { available = model.status() == ModelStatus.Available }
    if (!available) return null
    return key(selected, recipe.id, recipe.title, recipe.servings, recipe.ingredients, recipe.steps, model) {
        var open by remember { mutableStateOf(false) }
        if (open) Dialog({ open = false }, properties = DialogProperties(
            usePlatformDefaultWidth = false, decorFitsSystemWindows = false
        )) {
            RecipeChat(recipe, model) { open = false }
        }
        val launch: () -> Unit = { open = true }
        launch
    }
}

private val starters = listOf(
    "What can I use instead of an ingredient I'm missing?",
    "How do I make this ahead?",
    "How should I scale this for 8 people?"
)

// Keep a streaming reply in the same row as its final answer. The lazy
// list must not observe an empty partial after the last token has arrived.
private data class Conversation(val rows: List<RecipeTurn> = emptyList(), val waiting: Boolean = false) {
    fun append(question: String, answer: String, streaming: Boolean) =
        Conversation(rows + RecipeTurn(question, answer), streaming)
}

@Composable
private fun RecipeChat(recipe: Recipe, model: DeviceModel, close: () -> Unit) {
    var conversation by remember { mutableStateOf(Conversation()) }
    val rows = conversation.rows
    val waiting = conversation.waiting
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val scroll = rememberLazyListState()
    fun send(text: String) {
        val question = text.trim()
        val previous = conversation
        if (previous.waiting || question.isEmpty()) return
        conversation = previous.append(question, "", streaming = true)
        error = null
        input = ""
        scope.launch {
            try {
                val reply = model.askRecipe(recipe, previous.rows, question) { partial ->
                    conversation = previous.append(question, partial, streaming = true)
                }
                conversation = previous.append(question, reply, streaming = false)
            } catch (e: CancellationException) {
                conversation = previous
                throw e
            } catch (e: Exception) {
                conversation = previous
                error = modelMessage(e)
                input = question
            }
        }
    }
    LaunchedEffect(rows, error) {
        if (rows.isNotEmpty()) scroll.scrollToItem(rows.size * 2 + 1)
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
                    if (rows.isEmpty()) items(starters.size) { i ->
                        FilledTonalButton({ send(starters[i]) }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                            Text(starters[i], Modifier.fillMaxWidth())
                        }
                    }
                    items(rows.size * 2) { index ->
                        val turn = rows[index / 2]
                        val user = index % 2 == 0
                        ChatBubble(if (user) turn.question else turn.answer.ifBlank { "…" }, user)
                    }
                    item { Spacer(Modifier.height(1.dp)) }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(input, { input = it.take(QUESTION_LIMIT) }, Modifier.weight(1f),
                        enabled = !waiting, maxLines = 4, label = { Text("Ask Sous Chef") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { send(input) }))
                    Button({ send(input) }, enabled = input.isNotBlank() && !waiting) { Text("Send") }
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
