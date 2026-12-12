package com.georgevina.souschef

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature
import java.time.LocalDate

private enum class Removal(val action: String) {
    Checked("Clear checked"), All("Clear list"), Selected("Delete");
    fun title(n: Int): String {
        val plural = if (n == 1) "" else "s"
        return when (this) {
            Checked -> "Remove $n checked item$plural?"
            All -> if (n == 1) "Clear your shopping list?" else "Clear all $n items from your list?"
            Selected -> "Delete $n item$plural?"
        }
    }
}

@Composable
internal fun ShoppingScreen(state: KitchenState, kitchen: Kitchen, today: LocalDate,
                            review: () -> Unit, edit: (String) -> Unit) {
    val list = remember(state.items) { ShoppingList(state.items) }
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val ready = !state.busy && !state.error
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selection by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var menu by remember { mutableStateOf(false) }
    var removal by rememberSaveable { mutableStateOf<Removal?>(null) }
    var insights by rememberSaveable { mutableStateOf(false) }
    var aisle by rememberSaveable { mutableStateOf<String?>(null) }
    var draft by rememberSaveable { mutableStateOf("") }
    val selectedIds = remember(selection) { selection.toSet() }
    val selected = list.all.filter { it.id in selectedIds }
    fun stop() { selecting = false; selection = emptyList() }
    fun toggle(row: Food) {
        selection = if (row.id in selectedIds) selection - row.id else selection + row.id
    }
    fun add() {
        if (draft.isNotBlank() && ready && state.placement != null) {
            val submitted = draft
            kitchen.save(shoppingEntry(submitted, state.placement)) { if (draft == submitted) draft = "" }
        }
    }
    LaunchedEffect(list) {
        if (list.all.isEmpty()) stop()
        if (aisle !in list.aisles) aisle = null
    }
    BackHandler(selecting || insights || aisle != null) {
        if (selecting) stop() else if (insights) insights = false else aisle = null
    }
    removal?.let { mode ->
        val rows = when (mode) {
            Removal.All -> list.all
            Removal.Selected -> selected
            Removal.Checked -> list.cart
        }
        AlertDialog(onDismissRequest = { removal = null }, title = { Text(mode.title(rows.size)) },
            text = { Text("This removes groceries from the shopping list. Your pantry will stay the same.") },
            confirmButton = {
                TextButton({
                    kitchen.removeGroceries(rows) { removal = null; stop() }
                }, enabled = ready && rows.isNotEmpty()) { Text(mode.action, color = MaterialTheme.colorScheme.error) }
            }, dismissButton = { TextButton({ removal = null }) { Text("Cancel") } })
    }
    val fold = separatingFold()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val layout = cookLayout(maxWidth.value + 40, fold?.orientation == FoldingFeature.Orientation.HORIZONTAL)
        val split = layout != CookLayout.Single
        val showInsights = split || insights
        val body = @Composable {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().heightIn(min = 62.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (selecting) {
                        val all = selected.size == list.all.size
                        TextButton({
                            selection = if (all) emptyList() else list.all.map { it.id }
                        }) { Text(if (all) "Deselect All" else "Select All") }
                        Spacer(Modifier.weight(1f))
                        TextButton({ stop() }) { Text("Done") }
                    } else {
                        Text("Shopping", Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge,
                            fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold)
                        IconButton({ edit("new") }, enabled = ready) { Icon(Icons.Default.Add, "Add to list") }
                        Box {
                            IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "Shopping actions") }
                            DropdownMenu(menu, { menu = false }) {
                                if (!split) DropdownMenuItem({ Text("At a glance") }, { menu = false; insights = true })
                                DropdownMenuItem({ Text("Select items") }, {
                                    focus.clearFocus()
                                    menu = false; selecting = true; aisle = null
                                }, enabled = ready && list.all.isNotEmpty())
                                DropdownMenuItem({ Text("Share list") }, {
                                    menu = false
                                    val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, list.share())
                                    context.startActivity(Intent.createChooser(share, "Shopping list"))
                                }, enabled = list.open.isNotEmpty())
                                DropdownMenuItem({ Text("Clear checked") }, {
                                    menu = false; removal = Removal.Checked
                                }, enabled = ready && list.cart.isNotEmpty())
                                DropdownMenuItem({ Text("Clear list") }, {
                                    menu = false; removal = Removal.All
                                }, enabled = ready && list.all.isNotEmpty())
                            }
                        }
                    }
                }
                if (list.all.isNotEmpty() && !selecting) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("${list.cart.size} of ${list.all.size} bought", Modifier.weight(1f))
                        Button(review, enabled = ready && list.cart.isNotEmpty()) { Text("Put away (${list.cart.size})") }
                    }
                    LinearProgressIndicator(progress = { list.cart.size.toFloat() / list.all.size },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                }
                if (aisle != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Showing $aisle", Modifier.weight(1f))
                    TextButton({ aisle = null }) { Text("Show all") }
                }
                val titles = remember(state.recipes) { state.recipes.associate { it.id to it.title } }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(vertical = 8.dp)) {
                    if (list.all.isEmpty()) item {
                        InfoPanel("What do you need?", "Add groceries below, or add what a recipe is missing from its page.")
                    }
                    fun group(name: String, rows: List<Food>) {
                        item { SectionTitle(name) }
                        items(rows, key = { it.id }) { row ->
                            SwipeGrocery(ready && !selecting, { kitchen.delete(row) }) {
                                GroceryRow(row, titles[row.recipeId], ready, selecting, row.id in selectedIds,
                                    { if (selecting) toggle(row) else edit(row.id) },
                                    { if (selecting) toggle(row) else kitchen.save(row.copy(checked = !row.checked)) })
                            }
                        }
                    }
                    list.aisles.forEach { (name, rows) -> if (aisle == null || aisle == name) group(name, rows) }
                    if (list.cart.isNotEmpty()) group("In the cart · ${list.cart.size}", list.cart)
                }
                if (state.removedGroceries.isNotEmpty()) {
                    Snackbar(action = {
                        TextButton(kitchen::undoGroceries, enabled = ready) {
                            Text("Undo", color = MaterialTheme.colorScheme.inversePrimary)
                        }
                    }, dismissAction = {
                        IconButton(kitchen::dismissUndo) { Icon(Icons.Default.Close, "Dismiss undo") }
                    }) { Text("Removed ${state.removedGroceries.size} from your list") }
                }
                if (selecting) {
                    Button({ removal = Removal.Selected }, enabled = selected.isNotEmpty() && ready,
                        modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                        Text("Delete (${selected.size})")
                    }
                } else {
                    OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        singleLine = true, shape = RoundedCornerShape(20.dp),
                        placeholder = { Text("Add an item") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { if (draft.isBlank()) focus.clearFocus() else add() }),
                        trailingIcon = { TextButton({ add() }, enabled = ready && draft.isNotBlank()) { Text("Add") } })
                }
            }
        }
        val companion = @Composable {
            if (showInsights) ShoppingInsights(list, state, kitchen, today, aisle, split,
                close = { insights = false }, filter = {
                    aisle = if (it == aisle) null else it
                    insights = false
                })
        }
        when (layout) {
            CookLayout.Single -> if (insights) companion() else body()
            CookLayout.Beside -> Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Box(Modifier.weight(1.15f)) { body() }
                Box(Modifier.weight(1f)) { companion() }
            }
            CookLayout.Stacked -> Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.weight(1f)) { body() }
                Box(Modifier.weight(1f)) { companion() }
            }
        }
    }
}

@Composable
private fun SwipeGrocery(enabled: Boolean, remove: () -> Unit, content: @Composable () -> Unit) {
    val swipe = rememberSwipeToDismissBoxState()
    LaunchedEffect(swipe.currentValue) {
        if (swipe.currentValue == SwipeToDismissBoxValue.EndToStart) {
            // An undone item has the same key. Reset before it leaves composition.
            swipe.snapTo(SwipeToDismissBoxValue.Settled)
            if (enabled) remove()
        }
    }
    SwipeToDismissBox(state = swipe, enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = enabled, backgroundContent = {
            if (swipe.dismissDirection == SwipeToDismissBoxValue.EndToStart) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.error, RoundedCornerShape(16.dp))
                    .padding(end = 20.dp), contentAlignment = Alignment.CenterEnd) {
                    Icon(Icons.Default.Delete, "Delete", tint = MaterialTheme.colorScheme.onError)
                }
            }
        }) { content() }
}

@Composable
private fun GroceryRow(row: Food, recipe: String?, ready: Boolean, selecting: Boolean, selected: Boolean,
                       open: () -> Unit, toggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth(),
        color = if (selecting && selected) colors.primaryContainer else colors.surface) {
        Row(Modifier.clickable(enabled = ready, onClick = open).padding(start = 4.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Checkbox(if (selecting) selected else row.checked, { toggle() }, enabled = ready,
                modifier = Modifier.semantics { contentDescription = if (selecting) "Select ${row.name}" else "Bought ${row.name}" })
            Column(Modifier.weight(1f)) {
                Text(row.name, style = MaterialTheme.typography.titleMedium,
                    textDecoration = if (row.checked) TextDecoration.LineThrough else null,
                    color = if (row.checked) colors.onSurfaceVariant else colors.onSurface)
                if (recipe != null) Text(recipe, style = MaterialTheme.typography.bodySmall, color = colors.primary)
                if (row.note.isNotBlank()) Text(row.note, style = MaterialTheme.typography.bodySmall)
            }
            Text(row.amount, Modifier.padding(start = 8.dp).widthIn(max = 110.dp), color = colors.primary)
        }
    }
}
