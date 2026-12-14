package com.georgevina.souschef

import android.app.DatePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal class CartChanged : android.database.SQLException("Review checked items again")

internal data class Purchase(
    val id: String, val amount: String, val unit: String, val place: Place, val expires: LocalDate?,
    val original: String,
) {
    constructor(food: Food, scope: String = "local") : this(food.id,
        if (food.unspecified) "1" else food.quantity.toPlainString(),
        food.unit.ifBlank { "each" }, food.place, food.expires, food.foodVersion(scope))

    val valid get() = amountFrom(amount) != null && unit.isNotBlank()

    fun stock(food: Food, scope: String): Food {
        if (food.id != id || !food.checked || !food.shopping || original != food.foodVersion(scope))
            throw CartChanged()
        if (!valid) throw android.database.SQLException("Invalid purchase")
        return food.copy(quantity = requireNotNull(amountFrom(amount)), unspecified = false,
            unit = unit.trim(), place = place, expires = expires)
    }
}

internal fun List<Purchase>.reviewChanges(current: List<Purchase>): List<Purchase> {
    val saved = associateBy { it.id }
    return current.map { row -> saved[row.id]?.takeIf { it.original == row.original } ?: row }
}

private val purchaseSaver = listSaver<List<Purchase>, String>(
    save = { rows -> listOf("cart-v2") + rows.flatMap {
        listOf(it.id, it.amount, it.unit, it.place.name, it.expires?.toString().orEmpty(), it.original)
    } },
    restore = { values ->
        // Older saved drafts have no verifiable source. Require a fresh review.
        if (values.firstOrNull() != "cart-v2") emptyList() else values.drop(1).chunked(6).map {
            Purchase(it[0], it[1], it[2], Place.valueOf(it[3]), it[4].takeIf(String::isNotBlank)?.let(LocalDate::parse), it[5])
        }
    }
)

@Composable
internal fun PurchaseReview(checked: List<Food>, state: KitchenState, close: () -> Unit, save: (List<Purchase>) -> Unit) {
    val current = remember(checked, state.selected) { checked.map { Purchase(it, state.selected) } }
    var drafts by rememberSaveable(stateSaver = purchaseSaver) { mutableStateOf(current) }
    val names = remember(checked) { checked.associateBy { it.id } }
    val versions = remember(current) { current.associate { it.id to it.original } }
    val changed = current.size != drafts.size || drafts.any { it.original != versions[it.id] }
    BackHandler { if (!state.busy) close() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(close, enabled = !state.busy) { Text("Cancel") }
                Button({ save(drafts) }, enabled = !state.busy && !changed && drafts.isNotEmpty() && drafts.all { it.valid },
                    modifier = Modifier.weight(1f, fill = false)) { Text("Add to pantry") }
            }
            if (changed || current.isEmpty()) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
                    Text("Cart changed", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))
                    Text(if (current.isEmpty()) "There are no checked items left."
                        else "Review the latest checked items before putting them away. Your edits to unchanged items will stay.",
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    Button({
                        if (current.isEmpty()) close() else drafts = drafts.reviewChanges(current)
                    }, enabled = !state.busy, modifier = Modifier.padding(top = 12.dp)) {
                        Text(if (current.isEmpty()) "Back to list" else "Review changes")
                    }
                }
                return@Column
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
                item {
                    PageTitle("Put away · ${drafts.size}")
                    if (state.error) Text("Couldn’t put away your purchases. Check storage and try again.",
                        color = MaterialTheme.colorScheme.error)
                }
                items(drafts, key = { it.id }) { row ->
                    val food = names.getValue(row.id)
                    PurchaseCard(food, row) { updated ->
                        drafts = drafts.map { if (it.id == updated.id) updated else it }
                    }
                }
            }
        }
    }
}

@Composable
private fun PurchaseCard(food: Food, row: Purchase, update: (Purchase) -> Unit) {
    Card(shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(painterResource(row.place.symbol), null, tint = MaterialTheme.colorScheme.primary)
                Text(food.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold)
            }
            if (food.note.isNotBlank()) Text(food.note, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            AmountAndUnit(row.amount, amountFrom(row.amount) == null, row.unit, food.name, purchase = true,
                onAmount = { update(row.copy(amount = it)) }, onUnit = { update(row.copy(unit = it)) })
            if (!row.valid) Text(if (row.unit.isBlank()) "Choose a unit." else "Enter an amount greater than zero.",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            PlacePicker(row.place) { update(row.copy(place = it)) }
            ExpiryPicker(row.expires) { update(row.copy(expires = it)) }
        }
    }
}

@Composable
internal fun AmountAndUnit(
    amount: String, invalid: Boolean, unit: String, name: String,
    purchase: Boolean = false, allowNone: Boolean = false, stepper: Boolean = false,
    onAmount: (String) -> Unit, onUnit: (String) -> Unit
) {
    @Composable fun quantityField(modifier: Modifier) {
        OutlinedTextField(amount, { onAmount(it.take(20)) },
            if (purchase) modifier.semantics { contentDescription = "Amount of $name" } else modifier,
            label = { Text(if (purchase) "Amount" else "Quantity") }, isError = invalid, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    }
    if (stepper || largeText()) {
        if (stepper) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            quantityField(Modifier.weight(1f))
            val value = if (amount.isBlank()) BigDecimal.ZERO else Units.parse(amount)
            @Composable fun step(label: String, symbol: String, next: BigDecimal?) {
                val text = next?.stripTrailingZeros()?.toPlainString()
                IconButton({ text?.let(onAmount) }, enabled = text != null && text.length <= 20) {
                    Text(symbol, Modifier.semantics { contentDescription = label }, style = MaterialTheme.typography.titleLarge)
                }
            }
            step("Decrease quantity", "−", value?.takeIf { it.signum() > 0 }?.let { (it - BigDecimal.ONE).max(BigDecimal.ZERO) })
            step("Increase quantity", "+", value?.plus(BigDecimal.ONE))
        } else quantityField(Modifier.fillMaxWidth())
        FoodUnit(unit, Modifier.fillMaxWidth(), name, allowNone, update = onUnit)
    } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        quantityField(Modifier.weight(1f))
        FoodUnit(unit, Modifier.weight(1.2f), name, allowNone, update = onUnit)
    }
}

@Composable
internal fun FoodUnit(unit: String, modifier: Modifier, name: String, allowNone: Boolean,
                      maxLength: Int = 20, update: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val measure = Units.find(unit)
    val standard = measure != null && Units.pickerGroups.any { measure in it.second }
    val selected = if (standard) requireNotNull(measure).label else unit
    Box(modifier) {
        OutlinedTextField(unit, { update(it.take(maxLength)) }, Modifier.fillMaxWidth(),
            label = { Text("Unit") }, singleLine = true, isError = !allowNone && unit.isBlank(),
            trailingIcon = {
                IconButton({ focus.clearFocus(); menu = true }) {
                    Icon(Icons.Default.ArrowDropDown, if (name.isBlank()) "Choose unit" else "Choose unit for $name")
                }
            })
        DropdownMenu(menu, { menu = false }) {
            @Composable fun option(label: String) {
                DropdownMenuItem(text = { Text(label.ifEmpty { "No unit" }) }, onClick = { update(label); menu = false },
                    trailingIcon = { if (label == selected) Text("✓") })
            }
            if (allowNone) option("")
            if (unit.isNotBlank() && !standard) option(unit)
            Units.pickerGroups.forEach { (title, measures) ->
                Text(title, Modifier.padding(horizontal = 12.dp, vertical = 6.dp).semantics { heading() },
                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                measures.forEach { option(it.label) }
            }
        }
    }
}

@Composable
internal fun PlacePicker(place: Place, update: (Place) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Place.entries.forEach { location ->
            FilterChip(place == location, { update(location) }, { Text(location.name) })
        }
    }
}

internal val expiryShortcuts = listOf("3 days" to 3L, "1 week" to 7L, "2 weeks" to 14L,
    "1 month" to 30L, "6 months" to 182L)

internal fun LocalDate.expiryLabel() = "Expires " + format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))

// Preserve the highlighted day through recreation, but update the form
// only when the system calendar's confirmation button is pressed.
@Composable
internal fun KitchenCalendar(initial: LocalDate, earliest: LocalDate? = null,
                             cancel: () -> Unit, pick: (LocalDate) -> Unit) {
    val context = LocalContext.current
    val onPick by rememberUpdatedState(pick)
    val onCancel by rememberUpdatedState(cancel)
    var highlighted by rememberSaveable { mutableLongStateOf(initial.toEpochDay()) }
    DisposableEffect(context, earliest) {
        val day = LocalDate.ofEpochDay(highlighted)
        val dialog = DatePickerDialog(context, { _, year, month, d -> onPick(LocalDate.of(year, month + 1, d)) },
            day.year, day.monthValue - 1, day.dayOfMonth)
        if (earliest != null) dialog.datePicker.minDate =
            earliest.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        dialog.datePicker.setOnDateChangedListener { _, year, month, d ->
            highlighted = LocalDate.of(year, month + 1, d).toEpochDay()
        }
        dialog.setOnDismissListener { onCancel() }
        dialog.show()
        onDispose {
            dialog.setOnDismissListener(null)
            dialog.dismiss()
        }
    }
}

@Composable
internal fun ExpiryPicker(date: LocalDate?, update: (LocalDate?) -> Unit) {
    val focus = LocalFocusManager.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    var calendar by rememberSaveable { mutableStateOf(false) }
    fun pick(day: LocalDate?) { calendar = false; expanded = false; update(day) }
    if (calendar) KitchenCalendar(date ?: LocalDate.now(), cancel = { calendar = false }, pick = ::pick)
    Column {
        FlowRow {
            TextButton(onClick = { focus.clearFocus(); expanded = !expanded },
                modifier = Modifier.semantics {
                    stateDescription = if (expanded) "Expanded" else "Collapsed"
                }) {
                Text(date?.expiryLabel() ?: "Add expiry date", Modifier.weight(1f, fill = false))
                Icon(Icons.Default.ArrowDropDown, null, Modifier.rotate(if (expanded) 180f else 0f))
            }
            if (date != null) TextButton(onClick = { pick(null) }) { Text("Clear") }
        }
        if (expanded) {
            val today = LocalDate.now()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                expiryShortcuts.forEach { (label, days) ->
                    FilterChip(date == today.plusDays(days), { pick(LocalDate.now().plusDays(days)) }, { Text(label) })
                }
            }
            TextButton(onClick = { calendar = true }) { Text("Choose date") }
        }
    }
}
