package com.georgevina.souschef

import android.app.DatePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalDate

internal data class Purchase(
    val id: String, val amount: String, val unit: String, val place: Place, val expires: LocalDate?,
) {
    constructor(food: Food) : this(food.id, if (food.unspecified) "1" else food.quantity.toPlainString(),
        food.unit.ifBlank { "each" }, food.place, food.expires)
    val valid get() = amountFrom(amount) != null && unit.isNotBlank()

    fun stock(food: Food): Food {
        if (food.id != id || !food.checked || !food.shopping || !valid)
            throw android.database.SQLException("Review checked items again")
        return food.copy(quantity = requireNotNull(amountFrom(amount)), unspecified = false,
            unit = unit.trim(), place = place, expires = expires)
    }
}

private val purchaseSaver = listSaver<List<Purchase>, String>(
    save = { rows -> rows.flatMap { listOf(it.id, it.amount, it.unit, it.place.name, it.expires?.toString().orEmpty()) } },
    restore = { values -> values.chunked(5).map {
        Purchase(it[0], it[1], it[2], Place.valueOf(it[3]), it[4].takeIf(String::isNotBlank)?.let(LocalDate::parse))
    } }
)

@Composable
internal fun PurchaseReview(checked: List<Food>, state: KitchenState, close: () -> Unit, save: (List<Purchase>) -> Unit) {
    var drafts by rememberSaveable(stateSaver = purchaseSaver) { mutableStateOf(checked.map(::Purchase)) }
    val names = checked.associate { it.id to it.name }
    val changed = names.keys != drafts.map { it.id }.toSet()
    BackHandler { if (!state.busy) close() }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(close, enabled = !state.busy) { Text("Cancel") }
                Button({ save(drafts) }, enabled = !state.busy && !changed && drafts.isNotEmpty() && drafts.all { it.valid }) {
                    Text("Add to pantry")
                }
            }
            SectionTitle("Put away · ${drafts.size}")
            if (changed || state.error) Text("Couldn’t put away your purchases. Cancel and review your list again.",
                color = MaterialTheme.colorScheme.error)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(vertical = 16.dp)) {
                items(drafts, key = { it.id }) { row ->
                    val name = names[row.id] ?: return@items
                    fun update(value: Purchase) {
                        drafts = drafts.map { if (it.id == value.id) value else it }
                    }
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(name, style = MaterialTheme.typography.titleMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(row.amount, { update(row.copy(amount = it.take(20))) }, Modifier.weight(1f),
                                    label = { Text("Amount") }, isError = amountFrom(row.amount) == null, singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                                OutlinedTextField(row.unit, { update(row.copy(unit = it.take(20))) }, Modifier.weight(1f),
                                    label = { Text("Unit") }, isError = row.unit.isBlank(), singleLine = true)
                            }
                            PlacePicker(row.place) { update(row.copy(place = it)) }
                            ExpiryPicker(row.expires) { update(row.copy(expires = it)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PlacePicker(place: Place, update: (Place) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Place.entries.forEach { location ->
            FilterChip(place == location, { update(location) }, { Text(location.name) })
        }
    }
}

@Composable
internal fun ExpiryPicker(date: LocalDate?, update: (LocalDate?) -> Unit) {
    val context = LocalContext.current
    Row {
        TextButton(onClick = {
            val day = date ?: LocalDate.now().plusDays(3)
            DatePickerDialog(context, { _, year, month, d ->
                update(LocalDate.of(year, month + 1, d))
            }, day.year, day.monthValue - 1, day.dayOfMonth).show()
        }) { Text(if (date == null) "Add expiry date" else "Expires $date") }
        if (date != null) TextButton(onClick = { update(null) }) { Text("Clear") }
    }
}
