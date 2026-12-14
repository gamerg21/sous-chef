package com.georgevina.souschef

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import java.time.LocalDate

internal fun amountFrom(text: String) = Units.parse(text)?.takeIf { it.signum() > 0 }

@Composable
internal fun FoodEditor(
    original: Food?, shopping: Boolean, initialPlace: Place?, state: KitchenState, today: LocalDate,
    startScanning: Boolean, dismiss: () -> Unit, save: (Food, Boolean?, Food?) -> Unit,
    remove: () -> Unit, buy: (Food) -> Unit, changed: Boolean = false, reload: (() -> Unit)? = null
) {
    val busy = state.busy
    val error = state.error
    var brand by rememberSaveable { mutableStateOf(original?.brand.orEmpty()) }
    var barcode by rememberSaveable { mutableStateOf(original?.barcode.orEmpty()) }
    var productLoading by remember { mutableStateOf(false) }
    var lookupData by rememberSaveable { mutableStateOf<String?>(null) }
    var scanFirst by rememberSaveable { mutableStateOf(startScanning) }
    var scanner by rememberSaveable { mutableStateOf(startScanning) }
    var previewCode by rememberSaveable { mutableStateOf<String?>(null) }
    var hasSuggestions by rememberSaveable { mutableStateOf(false) }
    var scanLabel by rememberSaveable { mutableStateOf(false) }
    var suggestedName by rememberSaveable { mutableStateOf(false) }
    var suggestedBrand by rememberSaveable { mutableStateOf(false) }
    var suggestedAisle by rememberSaveable { mutableStateOf(false) }
    var editedAmount by rememberSaveable { mutableStateOf(false) }
    var suggestedAmount by rememberSaveable { mutableStateOf(false) }
    var suggestedNutrition by rememberSaveable { mutableStateOf(false) }
    var preferredPlace by rememberSaveable { mutableStateOf<Place?>(null) }
    var preferredReason by rememberSaveable { mutableStateOf<String?>(null) }
    val changedProduct = original?.foodFactsJSON != null &&
        !ProductLookup.sameCode(original.barcode, barcode)
    val productText = lookupData ?: original?.foodFactsJSON?.takeUnless { changedProduct }
    val facts = remember(productText) { productText.labelObject() }
    var nutrients by rememberSaveable {
        val values = if (facts.packageScan) original?.effectiveNutrition().orEmpty()
            else original?.nutritionJSON.labelObject().nutrients()
        mutableStateOf<List<String>>(values.inputs())
    }
    val nutrition = if (shopping) emptyMap() else nutrients.nutritionValues()
    val scannedFacts = facts?.takeIf { it.packageScan }?.optJSONObject("nutrition").nutrients()
    val nutritionText = if (facts.packageScan && original?.nutritionJSON == null && nutrition == scannedFacts)
        null else nutrition?.edit(original?.nutritionJSON)
    var aisle by rememberSaveable { mutableStateOf(original?.category) }
    var asking by rememberSaveable { mutableStateOf(false) }
    var photo by rememberSaveable { mutableStateOf(original?.photo) }
    var loading by remember { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf(original?.name.orEmpty()) }
    var amount by rememberSaveable { mutableStateOf(if (original?.unspecified == true) "" else original?.quantity?.toPlainString() ?: "1") }
    var unit by rememberSaveable { mutableStateOf(original?.unit ?: "each") }
    var note by rememberSaveable { mutableStateOf(original?.note.orEmpty()) }
    var chosen by rememberSaveable { mutableStateOf(original?.place) }
    var expiry by rememberSaveable { mutableStateOf(original?.takeUnless { it.out }?.expires?.toEpochDay()) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val refill = remember(state.items, name, brand, barcode, unit) {
        if (!shopping && original == null) RefillMatch.best(state.items, name, brand, barcode, unit) else null
    }
    var refillChoices by rememberSaveable { mutableStateOf(mapOf<String, Boolean>()) }
    val refilling = refill != null && (refillChoices[refill.target.id] ?: refill.defaultOn)
    val target = refill?.target?.takeIf { refilling }
    val category = aisle ?: if (shopping) remember(name) { Aisles.guess(name).orEmpty() } else ""
    val automatic = chosen ?: initialPlace ?: preferredPlace ?: target?.place
    val rule = if (automatic == null) remember(name, category, state.placement) {
        state.placement?.suggestion(name, category)
    } else null
    val knownPlace = automatic ?: rule?.place
    val suggested = suggestedStorage(name, !shopping && original == null && knownPlace == null &&
        !scanner && !scanLabel && !productLoading && state.placement != null)
    val place = knownPlace ?: suggested ?: Place.Pantry
    val reason = when {
        shopping || original != null || chosen != null -> null
        target != null && !target.out && target.place != automatic ->
            "This refill stays in ${target.place.name} unless you pick another location."
        initialPlace != null -> "Matches your ${initialPlace.name} filter"
        preferredPlace != null -> preferredReason
        target != null -> "Where the item you’re refilling is kept"
        rule != null -> "Suggested for ${rule.basis}"
        suggested != null -> "Suggested by Gemini Nano"
        else -> null
    }
    val unspecified = shopping && amount.isBlank()
    val quantity = if (unspecified) java.math.BigDecimal.ONE else if (shopping) amountFrom(amount) else Units.parse(amount)
    val date = expiry?.let(LocalDate::ofEpochDay)
    // Never show a previous product’s ingredients or package as the new
    // barcode’s. Reset only defaults supplied in this draft, keeping user edits.
    fun changeBarcode(next: String) {
        val different = !ProductLookup.sameCode(next, barcode)
        if (different && facts.packageScan &&
            original?.nutritionJSON == null && nutrition == scannedFacts) {
            nutrients = emptyMap<Nutrient, Double>().inputs()
        }
        if (different) {
            preferredPlace = null
            preferredReason = null
        }
        if (different && hasSuggestions) {
            hasSuggestions = false
            previewCode = null
            lookupData = null
            if (suggestedName) name = ""
            if (suggestedBrand) brand = ""
            if (suggestedAisle) aisle = null
            if (suggestedAmount) {
                amount = "1"
                unit = "each"
            }
            if (suggestedNutrition) nutrients = emptyMap<Nutrient, Double>().inputs()
        }
        barcode = next
    }
    fun applyScan(scan: ScannedProduct) {
        if (scan.code.isEmpty()) return
        val stocked = if (original == null) stockedProduct(state.items, scan.code) else null
        val code = stocked?.barcode?.let(ProductLookup::digits) ?: scan.code
        changeBarcode(code)
        val product = scan.product
        if (stocked == null && product == null) return
        val label = product?.facts ?: stocked?.foodFactsJSON.labelObject()
        hasSuggestions = true
        if (name.isBlank() || suggestedName) {
            suggestedName = true
            name = stocked?.name ?: product?.name.orEmpty()
        }
        if (brand.isBlank() || suggestedBrand) {
            suggestedBrand = true
            brand = stocked?.brand?.takeIf(String::isNotBlank)
                ?: label?.labelText("brand")?.substringBefore(',')?.trim().orEmpty()
        }
        if (aisle.isNullOrBlank() || suggestedAisle) {
            suggestedAisle = true
            aisle = stocked?.category?.takeIf(String::isNotBlank) ?: product?.category
        }
        preferredPlace = stocked?.place ?: label?.let {
            ProductParser.storage(it.labelText("storageText"), it.tags("categoriesTags"))
        }
        preferredReason = if (stocked != null) "Where you kept it last time"
            else "From the product’s storage details"
        if (!editedAmount && original == null && unit == "each" && Units.parse(amount)?.toDouble() == 1.0) {
            suggestedAmount = true
            val choices = label?.packageChoices().orEmpty()
            val choice = choices.firstOrNull { it.unit == stocked?.unit } ?: choices.firstOrNull()
            if (choice != null) {
                amount = choice.amount.inputText()
                unit = choice.unit
            } else if (stocked != null) unit = stocked.unit
        }
        if (nutrients.all { it.isBlank() } || suggestedNutrition) {
            suggestedNutrition = true
            nutrients = stocked?.effectiveNutrition()?.takeIf { it.isNotEmpty() }?.inputs()
                ?: label?.optJSONObject("nutrition").nutrients().inputs()
        }
        previewCode = if (product != null) scan.code else null
        lookupData = product?.facts?.toString() ?: stocked?.foodFactsJSON
    }
    fun submit(wasted: Boolean? = null) {
        if (quantity == null || busy || productLoading || nutrition == null) return
        val draft = (original ?: Food(name = "", shopping = shopping)).copy(
            name = name.trim(), note = note.trim(), photo = photo, quantity = quantity, unspecified = unspecified,
            unit = unit.trim(), place = place, expires = date, brand = brand.trim(), category = category, barcode = barcode.trim(),
            nutritionJSON = nutritionText, foodFactsJSON = productText?.takeUnless {
                facts.packageScan && nutrition.isEmpty()
            })
        if (wasted == null && original != null && !original.out && !shopping && draft.out && date != null && date < today) {
            asking = true
            return
        }
        save(if (refilling) requireNotNull(refill).apply(draft, chosen != null) else draft, wasted, target)
    }
    if (asking && !changed) OutcomePrompt(if (deleting) original?.name.orEmpty() else name, { asking = false }) { wasted ->
        asking = false
        if (deleting && original != null) save(original.copy(quantity = java.math.BigDecimal.ZERO), wasted, null)
        else submit(wasted)
    }
    BackHandler { if (!busy) { if (deleting) deleting = false else dismiss() } }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 20.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = dismiss, enabled = !busy) { Text("Cancel") }
                Button(enabled = !changed && !loading && !productLoading && nutrition != null && !busy && quantity != null && (shopping || unit.isNotBlank()) && name.isNotBlank(),
                    onClick = { deleting = false; submit() }) { Text("Save") }
            }
            if (error) Text("Couldn’t save. Check your storage and retry.", color = MaterialTheme.colorScheme.error)
            val scroll = rememberScrollState()
            LaunchedEffect(changed) { if (changed) scroll.scrollTo(0) }
            Column(Modifier.verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(if (original != null) "Edit item" else if (shopping) "New shopping item" else "New food",
                    style = MaterialTheme.typography.headlineMedium)
                if (reload != null) {
                    Text(if (changed) "This batch changed. Reload it before saving."
                        else "This item changed. Saving keeps other edits and lets you review conflicts.")
                    OutlinedButton(onClick = reload, enabled = !busy) { Text("Reload item") }
                }
                OutlinedTextField(name, { suggestedName = false; name = it.take(120) }, Modifier.fillMaxWidth(),
                    label = { Text("Food name") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
                if (!shopping) {
                    OutlinedTextField(brand, { suggestedBrand = false; brand = it.take(120) }, Modifier.fillMaxWidth(),
                        label = { Text("Brand (optional)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words))
                }
                if (!shopping && original == null) {
                    val names = remember(name, state.items) { pantryNames(state.items, name) }
                    if (names.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        names.forEach { suggestion ->
                            AssistChip(onClick = { suggestedName = false; name = suggestion },
                                label = { Text(suggestion) })
                        }
                    }
                }
                if (refill != null) {
                    Row(Modifier.fillMaxWidth().toggleable(refilling, role = Role.Switch) {
                        refillChoices = refillChoices + (refill.target.id to it)
                    }.heightIn(min = 48.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Switch(refilling, onCheckedChange = null)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text("Refill " + refill.target.name)
                            Text((if (refill.target.out) "Out" else refill.target.amount) + " · " + refill.target.place.name,
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                AmountAndUnit(amount, quantity == null, unit, name, allowNone = shopping, stepper = !shopping,
                    onAmount = { editedAmount = true; suggestedAmount = false; amount = it },
                    onUnit = { editedAmount = true; suggestedAmount = false; unit = it })
                if (quantity == null) Text(if (shopping) "Use a number greater than zero." else "Enter zero or a positive amount.", color = MaterialTheme.colorScheme.error)
                if (!shopping && facts != null) PackageControls(facts, quantity?.toDouble(), unit) { value, label ->
                    editedAmount = true
                    suggestedAmount = false
                    amount = value
                    unit = label
                }
                Text(if (shopping) "Put away in" else "Store in", style = MaterialTheme.typography.labelLarge)
                PlacePicker(place) { chosen = it }
                if (reason != null) Text(reason, style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)
                ExpiryPicker(date) { expiry = it?.toEpochDay() }
                OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text("Notes") })
                CategoryPicker(category) { suggestedAisle = false; aisle = it }
                if (!shopping) {
                    PhotoEditor(photo, loading || busy || productLoading, { loading = it }) { photo = it }
                    val savedProduct = remember(state.items, barcode, hasSuggestions, original) {
                        if (original == null && !hasSuggestions)
                            stockedProduct(state.items, ProductLookup.digits(barcode)) else null
                    }
                    BarcodeInput(barcode, savedProduct, busy || loading, ::changeBarcode, { productLoading = it },
                        { scanner = true }, ::applyScan)
                    OutlinedButton({ scanLabel = true }, enabled = !loading && !productLoading && !busy) { Text("Scan label") }
                    if (changedProduct) Text("Barcode changed. Check the name, quantity and shared nutrition before saving.",
                        style = MaterialTheme.typography.bodySmall)
                    if (facts.packageScan) Text("Scanned nutrition belongs to this package. Editing the values shares them with batches of the same name.",
                        style = MaterialTheme.typography.bodySmall)
                    else if (facts != null) ProductDetails(facts, previewCode)
                    NutritionEditor(nutrients, facts?.labelText("nutritionBasis") == "100ml") { suggestedNutrition = false; nutrients = it }
                }
                if (original != null && !busy && reload == null) {
                    if (!shopping) {
                        OutlinedButton(onClick = { buy(original) }, enabled = name == original.name &&
                            quantity == original.quantity && unit == original.unit && place == original.place &&
                            date == original.expires && note == original.note && photo == original.photo && !loading &&
                            nutritionText == original.nutritionJSON && productText == original.foodFactsJSON &&
                            !productLoading && nutrition != null && brand == original.brand && barcode == original.barcode && category == original.category, modifier = Modifier.fillMaxWidth()) {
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
    if (scanner) BarcodeScanner(barcode, if (original == null) state.items else emptyList(), {
        scanner = false
        if (scanFirst) dismiss()
    }) { scan ->
        scanner = false
        scanFirst = false
        applyScan(scan)
        if (scan.label) scanLabel = true
    }
    if (scanLabel) {
        val context = LocalContext.current.applicationContext
        val storage = remember(context) { ScanPages(context) }
        val reader = activeDeviceModel()
        androidx.compose.ui.window.Dialog(
            onDismissRequest = {}, properties = androidx.compose.ui.window.DialogProperties(
                usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false)
        ) {
            LabelScanner(storage, reader, { scanLabel = false }) { text, reading ->
                if (name.isBlank()) name = reading.name
                if (note.isBlank()) note = text.take(1000)
                if (brand.isBlank()) brand = reading.brand
                if (aisle.isNullOrBlank()) aisle = reading.category
                if (reading.place != null) {
                    preferredPlace = reading.place
                    preferredReason = "From the storage instructions on the label"
                }
                if (!editedAmount && original == null && amount == "1" && unit == "each" && reading.amount != null) {
                    amount = reading.amount.amount.inputText()
                    unit = reading.amount.unit
                }
                if (reading.nutrition.isNotEmpty() && productText == null && nutrients.all(String::isBlank) &&
                    original?.nutritionJSON == null) {
                    lookupData = reading.facts()
                    nutrients = reading.nutrition.inputs()
                    hasSuggestions = true
                    suggestedNutrition = true
                }
            }
        }
    }
}
