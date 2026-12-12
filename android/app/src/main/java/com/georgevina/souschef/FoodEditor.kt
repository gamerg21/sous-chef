package com.georgevina.souschef

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalDate

internal fun amountFrom(text: String) = Units.parse(text)?.takeIf { it.signum() > 0 }

@Composable
internal fun FoodEditor(
    original: Food?, shopping: Boolean, initialPlace: Place?, state: KitchenState, today: LocalDate,
    dismiss: () -> Unit, save: (Food, Boolean?) -> Unit, remove: () -> Unit, buy: (Food) -> Unit
) {
    val busy = state.busy
    val error = state.error
    var brand by rememberSaveable { mutableStateOf(original?.brand.orEmpty()) }
    var barcode by rememberSaveable { mutableStateOf(original?.barcode.orEmpty()) }
    var aisle by rememberSaveable { mutableStateOf(original?.category) }
    var asking by rememberSaveable { mutableStateOf(false) }
    var photo by rememberSaveable { mutableStateOf(original?.photo) }
    var loading by remember { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf(original?.name.orEmpty()) }
    var amount by rememberSaveable { mutableStateOf(if (original?.unspecified == true) "" else original?.quantity?.toPlainString() ?: "1") }
    var unit by rememberSaveable { mutableStateOf(original?.unit ?: "each") }
    var note by rememberSaveable { mutableStateOf(original?.note.orEmpty()) }
    var chosen by rememberSaveable { mutableStateOf(original?.place ?: initialPlace) }
    var expiry by rememberSaveable { mutableStateOf(original?.takeUnless { it.out }?.expires?.toEpochDay()) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val refill = remember(state.items, name, brand, barcode, unit) {
        if (!shopping && original == null) RefillMatch.best(state.items, name, brand, barcode, unit) else null
    }
    var refillChoice by rememberSaveable { mutableStateOf<String?>(null) }
    val refilling = refill != null && when (refillChoice) {
        refill.target.id -> true
        "-" + refill.target.id -> false
        else -> refill.defaultOn
    }
    val target = refill?.target?.takeIf { refilling }
    val category = aisle ?: if (shopping) remember(name) { Aisles.guess(name).orEmpty() } else ""
    val place = chosen ?: target?.place ?: remember(name, category, state.placement) { state.placement?.suggest(name, category) } ?: Place.Pantry
    val unspecified = shopping && amount.isBlank()
    val quantity = if (unspecified) java.math.BigDecimal.ONE else if (shopping) amountFrom(amount) else Units.parse(amount)
    val date = expiry?.let(LocalDate::ofEpochDay)
    fun submit(wasted: Boolean? = null) {
        if (quantity == null || busy) return
        val draft = (original ?: Food(name = "", shopping = shopping)).copy(
            name = name.trim(), note = note.trim(), photo = photo, quantity = quantity, unspecified = unspecified,
            unit = unit.trim(), place = place, expires = date, brand = brand.trim(), category = category, barcode = barcode.trim())
        if (wasted == null && original != null && !original.out && !shopping && draft.out && date != null && date < today) {
            asking = true
            return
        }
        save(if (refilling) requireNotNull(refill).apply(draft, chosen != null) else draft, wasted)
    }
    if (asking) OutcomePrompt(if (deleting) original?.name.orEmpty() else name, { asking = false }) { wasted ->
        asking = false
        if (deleting && original != null) save(original.copy(quantity = java.math.BigDecimal.ZERO), wasted)
        else submit(wasted)
    }
    BackHandler { if (!busy) { if (deleting) deleting = false else dismiss() } }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 20.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = dismiss, enabled = !busy) { Text("Cancel") }
                Button(enabled = !loading && !busy && quantity != null && (shopping || unit.isNotBlank()) && name.isNotBlank(),
                    onClick = { deleting = false; submit() }) { Text("Save") }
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
                if (quantity == null) Text(if (shopping) "Use a number greater than zero." else "Enter zero or a positive amount.", color = MaterialTheme.colorScheme.error)
                if (refill != null) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Switch(refilling, { refillChoice = if (it) refill.target.id else "-" + refill.target.id })
                        Column(Modifier.padding(start = 12.dp)) {
                            Text("Refill " + refill.target.name)
                            Text((if (refill.target.out) "Out" else refill.target.amount) + " · " + refill.target.place.name,
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Text(if (shopping) "Put away in" else "Store in", style = MaterialTheme.typography.labelLarge)
                PlacePicker(place) { chosen = it }
                ExpiryPicker(date) { expiry = it?.toEpochDay() }
                OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text("Notes") })
                if (!shopping) {
                    OutlinedTextField(brand, { brand = it.take(120) }, Modifier.fillMaxWidth(),
                        label = { Text("Brand (optional)") }, singleLine = true)
                }
                CategoryPicker(category) { aisle = it }
                if (!shopping) PhotoEditor(photo, loading || busy, { loading = it }) { photo = it }
                if (!shopping) OutlinedTextField(barcode, { barcode = it.take(64) }, Modifier.fillMaxWidth(),
                    label = { Text("Barcode (optional)") }, singleLine = true)
                if (original != null && !busy) {
                    if (!shopping) {
                        OutlinedButton(onClick = { buy(original) }, enabled = name == original.name &&
                            quantity == original.quantity && unit == original.unit && place == original.place &&
                            date == original.expires && note == original.note && photo == original.photo && !loading &&
                            brand == original.brand && barcode == original.barcode && category == original.category, modifier = Modifier.fillMaxWidth()) {
                            Text("Copy to shopping list")
                        }
                    }
                    if (deleting) {
                        Text("Remove ${original.name} from your ${if (shopping) "list" else "pantry"}?")
                        Row {
                            TextButton(onClick = { deleting = false }) { Text("Keep") }
                            TextButton(onClick = { if (original.past(today)) asking = true else remove() }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                        }
                    } else {
                        TextButton(onClick = { deleting = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }
}
