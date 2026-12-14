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
import androidx.compose.ui.unit.dp
import java.time.LocalDate

// Save editable values and fingerprints, never image bytes or product
// payloads. Old fingerprint-only pantry drafts still require a reload on change.
private val reviewSaver = listSaver<FoodReview, String>(
    save = { row ->
        listOf(row.scope, row.id, row.version) + ((row.grocery ?: row.pantry?.fields)?.let {
            listOf(it.name, it.amount.quantity?.toPlainString().orEmpty(), it.amount.unit, it.place.name,
                it.expires?.toString().orEmpty(), it.note, it.category)
        } ?: emptyList()) + (row.pantry?.let { listOf(it.brand, it.protectedVersion) } ?: emptyList())
    },
    restore = { values ->
        val fields = if (values.size == 3) null else GroceryFields(
            values[3], GroceryAmount(values[4].toBigDecimalOrNull()?.stripTrailingZeros(), values[5]),
            Place.valueOf(values[6]), values[7].ifEmpty { null }?.let(LocalDate::parse), values[8], values[9])
        val pantry = if (values.size == 12) PantryFields(requireNotNull(fields), values[10], values[11]) else null
        FoodReview(values[0], values[1], values[2], fields.takeIf { pantry == null }, pantry)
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
        val latest = remember(scope, row) { row?.let { FoodReview.editor(scope, it) } }
        val before = latest?.let { rememberSaveable(saver = reviewSaver) { it } }
        val mergeable = latest != null && before?.canMerge(latest) == true
        val changed = if (shopping) before?.grocery != latest?.grocery else before?.version != latest?.version
        var reload by rememberSaveable { mutableStateOf(false) }
        var pending by remember { mutableStateOf<Pair<Food, Boolean?>?>(null) }

        fun commit(draft: Food, wasted: Boolean?, target: Food?, decision: FoodDecision? = null) {
            val review = target?.let { FoodReview(scope, it) } ?: before
            kitchen.commitFood(scope, review, draft, wasted, decision,
                changed = if (before == null) null else ({ pending = draft to wasted })) {
                saved(kitchen.state.value.items.firstOrNull { it.id == draft.id } ?: draft)
            }
        }

        FoodEditor(row, shopping, initialPlace, state, today, id == "scan", dismiss,
            save = { draft, wasted, target -> commit(draft, wasted, target) },
            remove = { if (row != null) kitchen.delete(row, scope, dismiss) },
            buy = { kitchen.copyToList(scope, it, bought) },
            changed = changed && !mergeable, reload = if (changed) ({ reload = true }) else null)

        if (reload) AlertDialog(onDismissRequest = { reload = false },
            title = { Text("Discard your draft?") },
            text = { Text("Reloading replaces your edits with the latest saved item.") },
            confirmButton = { TextButton({ generation++ }) { Text("Discard and reload") } },
            dismissButton = { TextButton({ reload = false }) { Text("Keep editing") } })

        val submitted = pending
        if (submitted != null && row != null && mergeable) {
            val (draft, wasted) = submitted
            val fields = FieldReview()
            before.merge(row, draft, fields)
            fun resolve(keepMine: Boolean) {
                pending = null
                commit(draft, wasted, null, FoodDecision(latest.version, keepMine))
            }
            EditConflictDialog(fields.conflicts, state.busy, { pending = null }, ::resolve)
        }
    }
}
