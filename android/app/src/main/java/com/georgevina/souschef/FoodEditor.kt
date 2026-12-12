package com.georgevina.souschef

import android.app.DatePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalDate

internal fun amountFrom(text: String) = Units.parse(text)?.takeIf { it.signum() > 0 }

@Composable
internal fun FoodEditor(
    original: Food?, shopping: Boolean, initialPlace: Place?, placement: Placement?, busy: Boolean, error: Boolean,
    dismiss: () -> Unit, save: (Food) -> Unit, remove: () -> Unit, buy: (Food) -> Unit
) {
    var photo by rememberSaveable { mutableStateOf(original?.photo) }
    var loading by remember { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf(original?.name.orEmpty()) }
    var amount by rememberSaveable { mutableStateOf(original?.quantity?.toPlainString() ?: "1") }
    var unit by rememberSaveable { mutableStateOf(original?.unit?.ifBlank { "each" } ?: "each") }
    var note by rememberSaveable { mutableStateOf(original?.note.orEmpty()) }
    var chosen by rememberSaveable { mutableStateOf(original?.place ?: initialPlace) }
    var expiry by rememberSaveable { mutableStateOf(original?.expires?.toEpochDay()) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val place = chosen ?: remember(name, placement) { placement?.suggest(name) } ?: Place.Pantry
    val quantity = amountFrom(amount)
    val context = LocalContext.current
    val date = expiry?.let(LocalDate::ofEpochDay)
    BackHandler { if (!busy) { if (deleting) deleting = false else dismiss() } }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 20.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = dismiss, enabled = !busy) { Text("Cancel") }
                Button(enabled = !loading && !busy && quantity != null && unit.isNotBlank() && name.isNotBlank(),
                    onClick = {
                        save((original ?: Food(name = "", shopping = shopping)).copy(
                            name = name.trim(), photo = photo, note = note.trim(), quantity = requireNotNull(quantity), unspecified = false, unit = unit.trim(), place = place, expires = date
                        ))
                    }) { Text("Save") }
            }
            if (error) Text("Couldn’t save. Check your storage and retry.", color = MaterialTheme.colorScheme.error)
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(if (original != null) "Edit item" else if (shopping) "New shopping item" else "New food",
                    style = MaterialTheme.typography.headlineMedium)
                OutlinedTextField(name, { name = it.take(120) }, Modifier.fillMaxWidth(),
                    label = { Text("Food name") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(amount, { amount = it.take(20) }, Modifier.weight(1f),
                        label = { Text("Quantity") }, isError = quantity == null, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(unit, { unit = it.take(20) }, Modifier.weight(1f),
                        label = { Text("Unit") }, singleLine = true)
                }
                if (quantity == null) Text("Use a number greater than zero.", color = MaterialTheme.colorScheme.error)
                Text(if (shopping) "Put away in" else "Store in", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Place.entries.forEach { location ->
                        FilterChip(place == location, { chosen = location }, { Text(location.name) })
                    }
                }
                Row {
                    TextButton(onClick = {
                        val day = date ?: LocalDate.now().plusDays(3)
                        DatePickerDialog(context, { _, year, month, d ->
                            expiry = LocalDate.of(year, month + 1, d).toEpochDay()
                        }, day.year, day.monthValue - 1, day.dayOfMonth).show()
                    }) { Text(if (date == null) "Add expiry date" else "Expires $date") }
                    if (date != null) TextButton(onClick = { expiry = null }) { Text("Clear") }
                }
                OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text("Notes") })
                if (!shopping) PhotoEditor(photo, loading || busy, { loading = it }) { photo = it }
                if (original != null && !busy) {
                    if (!shopping) {
                        OutlinedButton(onClick = { buy(original) }, enabled = name == original.name &&
                            quantity == original.quantity && unit == original.unit && place == original.place &&
                            date == original.expires && note == original.note && photo == original.photo && !loading, modifier = Modifier.fillMaxWidth()) {
                            Text("Copy to shopping list")
                        }
                    }
                    if (deleting) {
                        Text("Remove ${original.name} from your ${if (shopping) "list" else "pantry"}?")
                        Row {
                            TextButton(onClick = { deleting = false }) { Text("Keep") }
                            TextButton(onClick = remove) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                        }
                    } else {
                        TextButton(onClick = { deleting = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }
}
