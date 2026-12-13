package com.georgevina.souschef

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.unit.dp
import java.time.LocalDate

// The pantry only needs a fingerprint. Keep grocery inputs for merging across
// activity recreation, without putting label JSON or image bytes in the Bundle.
private val reviewSaver = listSaver<FoodReview, String>(
    save = { row ->
        listOf(row.scope, row.id, row.version) + (row.grocery?.let {
            listOf(it.name, it.amount.quantity?.toPlainString().orEmpty(), it.amount.unit, it.place.name,
                it.expires?.toString().orEmpty(), it.note, it.category)
        } ?: emptyList())
    },
    restore = { values ->
        FoodReview(values[0], values[1], values[2], if (values.size == 3) null else GroceryFields(
            values[3], GroceryAmount(values[4].toBigDecimalOrNull()?.stripTrailingZeros(), values[5]),
            Place.valueOf(values[6]), values[7].ifEmpty { null }?.let(LocalDate::parse), values[8], values[9]))
    }
)

@Composable
internal fun ReviewedFoodEditor(
    id: String, shopping: Boolean, initialPlace: Place?, state: KitchenState, today: LocalDate,
    kitchen: Kitchen, dismiss: () -> Unit, bought: () -> Unit, saved: (Food) -> Unit,
) {
    val scope = state.selected
    val adding = id == "new" || id == "scan"
    val row = if (adding) null else state.items.find { it.id == id && it.shopping == shopping }
    if (!adding && row == null) {
        BackHandler { dismiss() }
        Column(Modifier.safeDrawingPadding().padding(20.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            InfoPanel("Item no longer available", if (shopping)
                "This grocery was removed or put away. Your draft won’t put it back on the list."
                else "This batch was removed from your pantry.")
            Button(dismiss) { Text("Close") }
        }
        return
    }

    var generation by rememberSaveable { mutableIntStateOf(0) }
    key(scope, id, generation) {
        val before = row?.let { rememberSaveable(saver = reviewSaver) { FoodReview(scope, it) } }
        val latest = remember(scope, row) { row?.let { FoodReview(scope, it) } }
        val changed = if (shopping) before?.grocery != latest?.grocery else before != latest
        var reload by rememberSaveable { mutableStateOf(false) }
        var pending by remember { mutableStateOf<Food?>(null) }

        fun commit(draft: Food, wasted: Boolean?, target: Food?, decision: GroceryDecision? = null) {
            val review = target?.let { FoodReview(scope, it) } ?: before
            kitchen.commitFood(scope, review, draft, wasted, decision,
                changed = if (before == null) null else ({ if (shopping) pending = draft })) { saved(draft) }
        }

        FoodEditor(row, shopping, initialPlace, state, today, id == "scan", dismiss,
            save = { draft, wasted, target -> commit(draft, wasted, target) },
            remove = { if (row != null) kitchen.delete(row, scope, dismiss) },
            buy = { kitchen.copyToList(scope, it, bought) },
            changed = changed && !shopping, reload = if (changed) ({ reload = true }) else null)

        if (reload) AlertDialog(onDismissRequest = { reload = false },
            title = { Text("Discard your draft?") },
            text = { Text("Reloading replaces your edits with the latest saved item.") },
            confirmButton = { TextButton({ generation++ }) { Text("Discard and reload") } },
            dismissButton = { TextButton({ reload = false }) { Text("Keep editing") } })

        val draft = pending
        if (draft != null && row != null && before?.grocery != null && latest != null) {
            val conflicts = mutableListOf<GroceryConflict>()
            before.grocery.merge(row, draft, conflicts)
            fun resolve(keepMine: Boolean) {
                pending = null
                commit(draft, null, null, GroceryDecision(latest.version, keepMine))
            }
            GroceryConflictDialog(conflicts, state.busy, { pending = null }, ::resolve)
        }
    }
}

// Let the choices scroll with the comparison. Three stacked actions plus a
// fixed title can otherwise leave no room for the values in a short window.
@Composable
internal fun GroceryConflictDialog(conflicts: List<GroceryConflict>, busy: Boolean,
                                   back: () -> Unit, resolve: (Boolean) -> Unit) {
    val density = LocalDensity.current
    Dialog(onDismissRequest = back) {
        CompositionLocalProvider(LocalDensity provides density) {
            Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Review changes", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                    if (conflicts.isEmpty()) Text("The item changed again. Review your draft before saving.")
                    else {
                        Text("Choose which edits to keep. All other changes will be saved.")
                        conflicts.forEach {
                            HorizontalDivider()
                            Text("${it.label}\nHousehold · ${it.household}\nYours · ${it.mine}")
                        }
                        Button({ resolve(true) }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Use my changes") }
                        OutlinedButton({ resolve(false) }, Modifier.fillMaxWidth(), enabled = !busy) {
                            Text("Use household changes")
                        }
                    }
                    TextButton(back, Modifier.fillMaxWidth()) { Text("Keep editing") }
                }
            }
        }
    }
}
