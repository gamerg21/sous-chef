package com.georgevina.souschef

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import java.time.LocalDate

private enum class Removal(val action: String) {
    Checked("Clear checked"), All("Clear list"), Selected("Delete");
    fun rows(list: ShoppingList, selected: List<Food>) = when (this) {
        All -> list.all
        Checked -> list.cart
        Selected -> selected
    }

    fun title(n: Int): String {
        val plural = if (n == 1) "" else "s"
        return when (this) {
            Checked -> "Remove $n checked item$plural?"
            All -> if (n == 1) "Clear your shopping list?" else "Clear all $n items from your list?"
            Selected -> "Delete $n item$plural?"
        }
    }
}

private data class RemovalReview(val mode: Removal, val rows: List<Food>)

@Composable
internal fun ShoppingScreen(state: KitchenState, kitchen: Kitchen, today: LocalDate,
                            review: () -> Unit, edit: (String) -> Unit, assistant: () -> Unit) {
    val list = remember(state.items) { ShoppingList(state.items) }
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val ready = !state.busy && !state.error
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selection by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var menu by remember { mutableStateOf(false) }
    var sorting by remember(state.selected) { mutableStateOf<List<Food>?>(null) }
    sorting?.let { open ->
        SortAislesDialog(state.selected, open, ready, kitchen::updateAisles) { sorting = null }
    }
    // A fresh screen must never recreate a destructive prompt from newer rows.
    var removal by remember(state.selected) { mutableStateOf<RemovalReview?>(null) }
    var insights by rememberSaveable { mutableStateOf(false) }
    var aisle by rememberSaveable { mutableStateOf<String?>(null) }
    val entryFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var draft by rememberSaveable { mutableStateOf("") }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    // Keep the submitted text available for retry. A new keystroke owns a
    // fresh draft, even if it happens to spell the exact same request.
    val entry = if (pending == null) draft else ""
    LaunchedEffect(pending, ready, list) {
        val id = pending ?: return@LaunchedEffect
        val current = kitchen.state.value
        if (!ready || current.busy || current.error || current.selected != state.selected) return@LaunchedEffect
        if (kitchen.lastQuickAdd == id || current.items.any { it.id == id }) draft = ""
        pending = null
    }
    val selectedIds = remember(selection) { selection.toSet() }
    val selected = list.all.filter { it.id in selectedIds }
    fun reviewRemoval(mode: Removal) {
        val rows = mode.rows(list, selected)
        if (rows.isNotEmpty()) removal = RemovalReview(mode, rows)
    }
    fun stop() { selecting = false; selection = emptyList() }
    fun toggle(row: Food) {
        selection = if (row.id in selectedIds) selection - row.id else selection + row.id
    }
    fun add() {
        if (pending != null || draft.isBlank() || !ready || state.placement == null) return
        val row = shoppingEntry(draft, state.placement)
        if (kitchen.quickAdd(state.selected, row)) {
            pending = row.id
            entryFocus.requestFocus()
            keyboard?.show()
        }
    }
    LaunchedEffect(list) {
        if (list.all.isEmpty()) stop()
        if (aisle !in list.aisles) aisle = null
    }
    BackHandler(selecting || insights || aisle != null) {
        if (selecting) stop() else if (insights) insights = false else aisle = null
    }
    val scroll = rememberLazyListState()
    val swipes = rememberRowSwipes(scroll, state.selected, list, ready, selecting, aisle, insights, menu)
    removal?.let { (mode, rows) ->
        val changed = mode.rows(list, selected) != rows
        if (changed) {
            AlertDialog(onDismissRequest = { removal = null }, title = { Text("Shopping list changed") },
                text = { Text("Nothing was removed. Check the latest groceries before trying again.") },
                confirmButton = { TextButton({ removal = null }) { Text("Back to list") } })
        } else AlertDialog(onDismissRequest = { removal = null }, title = { Text(mode.title(rows.size)) },
            text = { Text("This removes groceries from the shopping list. Your pantry will stay the same.") },
            confirmButton = {
                TextButton({
                    val title = when (mode) {
                        Removal.Checked -> "${rows.size} checked items"
                        Removal.All -> "the shopping list"
                        Removal.Selected -> null
                    }
                    kitchen.removeFoods(rows, title, state.selected) { removal = null; stop() }
                }, enabled = ready && rows.isNotEmpty()) { Text(mode.action, color = MaterialTheme.colorScheme.error) }
            }, dismissButton = { TextButton({ removal = null }) { Text("Cancel") } })
    }
    val layout = glanceLayout()
    val split = layout != CookLayout.Single
    // Folding away the companion pane must not hide groceries. A filter
    // chosen in the phone sheet still survives a phone-only rotation.
    var wasSplit by rememberSaveable { mutableStateOf(split) }
    LaunchedEffect(split) {
        if (wasSplit && !split) aisle = null
        wasSplit = split
    }
    GlancePanes(layout, insights, { insights = false }, insights = {
        ShoppingInsights(list, state, kitchen, today, aisle, layout, selecting, { insights = false }) {
            aisle = if (it == aisle) null else it
            insights = false
        }
    }) {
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
                    PageTitle("Shopping", Modifier.weight(1f))
                    IconButton({ edit("new") }, enabled = ready) { Icon(Icons.Default.Add, "Add to list") }
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "Shopping actions") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Kitchen assistant") }, {
                                focus.clearFocus()
                                menu = false
                                assistant()
                            }, enabled = ready)
                            if (!split) DropdownMenuItem({ Text("At a glance") }, { focus.clearFocus(); menu = false; insights = true })
                            DropdownMenuItem({ Text("Sort into aisles") }, {
                                focus.clearFocus()
                                menu = false
                                sorting = list.open
                            }, enabled = ready && list.open.isNotEmpty())
                            DropdownMenuItem({ Text("Put purchases away") }, {
                                focus.clearFocus()
                                menu = false
                                review()
                            }, enabled = ready && list.cart.isNotEmpty())
                            DropdownMenuItem({ Text("Select items") }, {
                                focus.clearFocus()
                                menu = false; selecting = true; aisle = null
                            }, enabled = ready && list.all.isNotEmpty())
                            DropdownMenuItem({ Text("Share list") }, {
                                menu = false
                                val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, list.share())
                                context.startActivity(Intent.createChooser(share, "Shopping list"))
                            }, enabled = list.open.isNotEmpty())
                            HorizontalDivider()
                            @Composable
                            fun clear(mode: Removal, enabled: Boolean) {
                                DropdownMenuItem({ Text(mode.action) }, {
                                    menu = false
                                    reviewRemoval(mode)
                                }, enabled = ready && enabled,
                                    colors = MenuDefaults.itemColors(textColor = colors.error))
                            }
                            clear(Removal.Checked, list.cart.isNotEmpty())
                            clear(Removal.All, list.all.isNotEmpty())
                        }
                    }
                }
            }
            if (list.all.isNotEmpty() && !selecting) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val inCart = list.cart.size
                    if (inCart > 0) CircularProgressIndicator(progress = { inCart.toFloat() / list.all.size },
                        modifier = Modifier.size(22.dp).clearAndSetSemantics {}, strokeWidth = 3.dp,
                        trackColor = colors.surfaceVariant)
                    Text("$inCart of ${list.all.size} bought", Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    if (inCart > 0) Box(Modifier.weight(1.2f), contentAlignment = Alignment.CenterEnd) {
                        FilledTonalButton(review, enabled = ready,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
                            Text("Put away ($inCart)")
                        }
                    }
                }
            }
            aisle?.let { name ->
                TrailingDetailRow(minimumLeadingWidth = 144.dp, leading = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(painterResource(remember(name) { categorySymbol(name) }), null, Modifier.size(20.dp), tint = colors.primary)
                        Text("Showing $name", style = MaterialTheme.typography.titleSmall)
                    }
                }, trailing = {
                    TextButton({ aisle = null }, Modifier.testTag("listShowAll")) { Text("Show all") }
                })
            }
            val titles = remember(state.recipes) { state.recipes.associate { it.id to it.title } }
            LazyColumn(Modifier.weight(1f).testTag("shoppingList"), state = scroll, contentPadding = PaddingValues(bottom = 10.dp)) {
                if (list.all.isEmpty()) item {
                    InfoPanel("What do you need?", "Add groceries below, or add what a recipe is missing from its page.")
                }
                fun group(name: String, rows: List<Food>, cart: Boolean = false) {
                    val checkout = cart && !selecting
                    item { GroceryHeading(name, cart) }
                    itemsIndexed(rows, key = { _, row -> if (cart) "cart-${row.id}" else "open-${row.id}" }) { index, row ->
                        val remove = { kitchen.delete(row, state.selected) }
                        val last = index == rows.lastIndex && !checkout
                        val top = if (index == 0) 22.dp else 0.dp
                        val bottom = if (last) 22.dp else 0.dp
                        val shape = RoundedCornerShape(top, top, bottom, bottom)
                        SwipeActions(swipes, row.id, row.name, ready && !selecting,
                            trailing = listOf(removeAction(row.name, remove)), shape = shape,
                            summaryContent = {
                                Text(row.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    textDecoration = if (row.checked) TextDecoration.LineThrough else null)
                                if (!largeText() && row.shoppingAmount.isNotBlank()) {
                                    Text(row.shoppingAmount, Modifier.widthIn(max = 92.dp), maxLines = 1,
                                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                }
                            }) {
                            GroceryRow(row, titles[row.recipeId], ready, selecting, row.id in selectedIds,
                                shape, last, remove,
                                { if (selecting) toggle(row) else edit(row.id) },
                                { if (selecting) toggle(row) else kitchen.markBought(state.selected, row) })
                        }
                    }
                    if (checkout) item {
                        Surface(onClick = review, modifier = Modifier.fillMaxWidth(), enabled = ready,
                            shape = RoundedCornerShape(bottomStart = 22.dp, bottomEnd = 22.dp)) {
                            Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(painterResource(R.drawable.pantry), null, Modifier.size(22.dp), tint = colors.primary)
                                Text("Put ${rows.size} away in the pantry", color = colors.primary,
                                    style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
                list.aisles.forEach { (name, rows) -> if (aisle == null || aisle == name) group(name, rows) }
                if (list.cart.isNotEmpty()) group("In the cart · ${list.cart.size}", list.cart, cart = true)
            }
            if (selecting) {
                Button({ reviewRemoval(Removal.Selected) }, enabled = selected.isNotEmpty() && ready,
                    modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                    Text("Delete (${selected.size})")
                }
            } else {
                OutlinedTextField(entry, { pending = null; draft = it },
                    Modifier.testTag("shoppingQuickEntry").focusRequester(entryFocus).fillMaxWidth().padding(vertical = 8.dp),
                    singleLine = true, shape = CircleShape,
                    leadingIcon = { Icon(Icons.Default.Add, null, tint = colors.primary) },
                    placeholder = { Text(if (largeText()) "Add an item" else "Add an item, e.g. 2 lb chicken",
                        maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (entry.isBlank()) focus.clearFocus() else add() }),
                    colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = colors.surface,
                        unfocusedBorderColor = colors.outlineVariant),
                    trailingIcon = if (entry.isEmpty()) null else {
                        { TextButton({ add() }, enabled = ready && entry.isNotBlank()) { Text("Add") } }
                    })
            }
        }
    }
}

@Composable
private fun GroceryHeading(name: String, cart: Boolean) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (cart) Icon(Icons.Default.CheckCircle, null, Modifier.size(16.dp), tint = color)
        else Icon(painterResource(remember(name) { categorySymbol(name) }), null, Modifier.size(16.dp), tint = color)
        Text(name, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = color)
    }
}

@Composable
private fun GroceryRow(row: Food, recipe: String?, ready: Boolean, selecting: Boolean, selected: Boolean,
                       shape: RoundedCornerShape, last: Boolean, remove: () -> Unit, open: () -> Unit, toggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val checked = if (selecting) selected else row.checked
    Surface(shape = shape, modifier = Modifier.fillMaxWidth(),
        color = if (selecting && selected) colors.primaryContainer else colors.surface) {
        Column {
            Row(Modifier.clickable(enabled = ready, onClick = open, onClickLabel = if (selecting) null else "Edit item")
                .semantics {
                    if (ready && !selecting) customActions = listOf(CustomAccessibilityAction("Delete") { remove(); true })
                }.padding(start = 6.dp, end = 16.dp, top = 3.dp, bottom = 3.dp),
                verticalAlignment = if (largeText()) Alignment.Top else Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).toggleable(checked, enabled = ready, role = Role.Checkbox, onValueChange = { toggle() })
                    .semantics { contentDescription = if (selecting) "Select ${row.name}" else "Bought ${row.name}" },
                    contentAlignment = Alignment.Center) {
                    val size = if (largeText()) 32.dp else 26.dp
                    if (checked) Icon(Icons.Default.CheckCircle, null, Modifier.size(size), tint = colors.primary)
                    else Spacer(Modifier.size(size - 4.dp).border(2.dp, colors.outline, CircleShape))
                }
                TrailingDetailRow(Modifier.weight(1f).padding(start = 4.dp, top = 9.dp, bottom = 9.dp),
                    minimumLeadingWidth = if (largeText()) 160.dp else 120.dp, leading = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(row.name, style = MaterialTheme.typography.bodyLarge,
                            textDecoration = if (row.checked) TextDecoration.LineThrough else null,
                            color = if (row.checked) colors.onSurfaceVariant else colors.onSurface)
                        if (recipe != null) Row(horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(painterResource(R.drawable.recipes), null, Modifier.size(14.dp), tint = colors.onSurfaceVariant)
                            Text(recipe, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        if (row.note.isNotBlank()) Text(row.note, style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant)
                    }
                }, trailing = {
                    val amount = row.shoppingAmount
                    if (amount.isNotBlank()) Text(amount, color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"))
                })
            }
            if (!last) HorizontalDivider(Modifier.padding(start = 58.dp), color = colors.outlineVariant.copy(alpha = .6f))
        }
    }
}
