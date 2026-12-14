package com.georgevina.souschef

import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.text.NumberFormat
import kotlinx.coroutines.*
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun Double.inputText() = toBigDecimal().stripTrailingZeros().toPlainString()
internal fun Nutrition.inputs() = ArrayList(Nutrient.entries.map { get(it)?.inputText().orEmpty() })

private fun String.readValue() = replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
internal fun List<String>.nutritionValues(): Nutrition? {
    val values = mutableMapOf<Nutrient, Double>()
    for (field in Nutrient.entries) {
        val raw = get(field.ordinal)
        if (raw.isNotBlank()) values[field] = raw.readValue() ?: return null
    }
    return values
}

@Composable
internal fun NutritionEditor(entries: List<String>, liquid: Boolean, update: (List<String>) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val invalid = entries.nutritionValues() == null
    OutlinedButton({ expanded = !expanded }, Modifier.fillMaxWidth()) {
        Text(if (liquid) "Nutrition per 100 ml" else "Nutrition per 100 g")
    }
    if (expanded) {
        Text("Shared by every batch with this food name. Recipes use these values to estimate nutrition.",
            style = MaterialTheme.typography.bodyMedium)
        for (n in Nutrient.entries) {
            val text = entries[n.ordinal]
            OutlinedTextField(text, { value ->
                if (value.length <= 16) update(ArrayList(entries).apply { set(n.ordinal, value) })
            }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(n.label) },
                suffix = { Text(n.unit) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                isError = text.isNotBlank() && text.readValue() == null)
        }
    }
    if (invalid) Text("Enter zero or a positive number for each nutrient.", color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun RecipeNutritionCard(recipe: Recipe, items: List<Food>) {
    val stated = listOf(recipe.caloriesKcal, recipe.proteinGrams, recipe.carbsGrams, recipe.fatGrams)
    val estimate = remember(recipe, items) { if (stated.any { it != null }) null else recipe.estimate(items) }
    if (estimate?.counted == 0) return
    val format = remember { NumberFormat.getNumberInstance().apply { maximumFractionDigits = 0 } }
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (estimate == null) "Nutrition per serving" else "Estimated from your pantry",
                fontWeight = FontWeight.SemiBold)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = if (maxWidth.value / androidx.compose.ui.platform.LocalDensity.current.fontScale >= 344f) 4 else 2
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (row in Nutrient.entries.take(4).chunked(columns)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (n in row) {
                                val value = if (estimate == null) stated[n.ordinal] else estimate.perServing[n]
                                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(value?.let(format::format) ?: "—", style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold)
                                    Text(n.label + if (value == null) "" else " · " + n.unit,
                                        style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
            if (estimate != null) {
                Text("Per serving · Ingredients counted · ${estimate.counted} of ${recipe.ingredients.size}" +
                    (if (estimate.approximate) " · volumes assume water density." else "."),
                    style = MaterialTheme.typography.bodySmall)
                if (estimate.missing.isNotEmpty()) {
                    var expanded by rememberSaveable(recipe.id) { mutableStateOf(false) }
                    TextButton({ expanded = !expanded }) { Text(if (expanded) "Hide details" else "What wasn’t counted?") }
                    if (expanded) for (line in estimate.missing) Text(line, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private fun PackageChoice.title(): String {
    val plural = if (amount == 1.0) unit else when (unit) {
        "can", "bag", "bottle", "jar" -> unit + "s"
        "box" -> "boxes"
        "pkg" -> "packages"
        else -> unit
    }
    return Units.format(amount) + " " + plural
}

@Composable
internal fun PackageControls(facts: JSONObject, quantity: Double?, unit: String, update: (String, String) -> Unit) {
    val choices = facts.packageChoices()
    val selected = choices.firstOrNull { it.unit == (Units.find(unit)?.label ?: unit) }
    val ratio = if (selected != null && quantity != null) quantity / selected.amount else 0.0
    val count = if (ratio in 1.0..1e7 && abs(ratio - ratio.roundToInt()) < 0.001) ratio.roundToInt() else null
    fun choose(choice: PackageChoice, n: Int) = update(
        (choice.amount.toBigDecimal() * n.toBigDecimal()).stripTrailingZeros().toPlainString(), choice.unit)
    val pack = facts.optJSONObject("packaging")
    val serving = facts.optJSONObject("serving")
    if (choices.isNotEmpty()) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (choice in choices) FilterChip(choice == selected,
                { choose(choice, count ?: 1) }, { Text(choice.title()) })
        }
        if (count != null && selected != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton({ choose(selected, count - 1) }, enabled = count > 1) { Text("−") }
                Text(if (count == 1) "1 package" else "$count packages")
                OutlinedButton({ choose(selected, count + 1) }) { Text("+") }
            }
        }
    }
    val descriptions = listOfNotNull(pack?.labelText("text"),
        pack?.numberValue("eachAmount")?.let { Units.amount(it, pack.labelText("eachUnit").orEmpty()) + " each" },
        serving?.numberValue("perPackage")?.takeIf { it >= 2 }?.let { n ->
            "About " + Units.format(n) + " servings" + (serving.numberValue("amount")?.let {
                " of " + Units.amount(it, serving.labelText("unit") ?: "g")
            } ?: "")
        })
    if (descriptions.isNotEmpty()) Text(descriptions.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun ProductDetails(facts: JSONObject, lookupCode: String?) {
    val context = LocalContext.current
    val url = lookupCode?.let { ProductLookup.preview(facts, it) }
    if (url != null) key(url) {
        val thumbnail by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null) {
            if (ProductSettings(context).enabled) {
                try {
                    value = withContext(Dispatchers.IO) {
                        PhotoCodec.decode(RecipeWeb.photo(url), 240).asImageBitmap()
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { /* Keep the text label available offline. */ }
            }
        }
        thumbnail?.let { Image(it, "Package front", Modifier.size(72.dp)) }
    }
    val badges = listOfNotNull(facts.labelText("nutriscoreGrade")?.uppercase()?.let { "Nutri-Score $it" },
        facts.numberValue("novaGroup")?.let { "NOVA ${it.toInt()}" }) + facts.badges()
    if (badges.isNotEmpty()) Text(badges.joinToString(" · "), fontWeight = FontWeight.SemiBold)
    val nutrients = facts.optJSONObject("nutritionPerServing").nutrients()
    val serving = facts.optJSONObject("serving")
    val size = serving?.numberValue("amount")?.let { Units.amount(it, serving.labelText("unit") ?: "g") }
        ?: serving?.labelText("text")
    if (nutrients.isNotEmpty()) Text("Per serving" + (size?.let { " ($it)" } ?: "") + " · " + nutrients.entries.joinToString(" · ") { (n, v) ->
        n.label + " " + v.inputText() + " " + n.unit
    }, style = MaterialTheme.typography.bodySmall)
    val allergens = facts.tags("allergensTags")
    val traces = facts.tags("tracesTags")
    if (allergens.isNotEmpty()) Text("Allergens · " + allergens.joinToString(transform = ::labelWords),
        color = MaterialTheme.colorScheme.error)
    if (traces.isNotEmpty()) Text("May contain · " + traces.joinToString(transform = ::labelWords))
    facts.labelText("storageText")?.let { Text(it) }
    facts.labelText("ingredientsText")?.let { ingredients ->
        var visible by rememberSaveable(ingredients) { mutableStateOf(false) }
        TextButton({ visible = !visible }) { Text(if (visible) "Hide ingredients" else "Show ingredients") }
        if (visible) Text(ingredients, style = MaterialTheme.typography.bodyMedium)
    }
    Text("Product data © Open Food Facts contributors (ODbL). Check the package for current ingredients and allergens.",
        style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun BarcodeInput(barcode: String, savedProduct: Food?, busy: Boolean, update: (String) -> Unit,
                          loading: (Boolean) -> Unit, live: () -> Unit, found: (ScannedProduct) -> Unit) {
    val context = LocalContext.current
    val settings = remember { ProductSettings(context) }
    var searching by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var error by rememberSaveable(barcode) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(found)
    val code = ProductLookup.digits(barcode)
    val free = !busy && !searching && !scanning
    OutlinedTextField(barcode, { update(it.take(64)) }, Modifier.fillMaxWidth(),
        label = { Text("Barcode (optional)") }, singleLine = true, enabled = free,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    PhotoInput("Scan barcode", busy || searching || scanning, { scanning = it; loading(it) },
        { requireNotNull(ProductLookup.readBarcode(it)) }, { latest(ScannedProduct(it)) }, barcode = true, live = live) {
        if (settings.enabled && barcode.isNotBlank()) Button({
            error = null
            if (code.length !in 8..14) error = "Enter a barcode with 8–14 digits."
            else {
                searching = true
                loading(true)
                scope.launch {
                    try {
                        val product = withContext(Dispatchers.IO) { ProductLookup.lookup(code, settings) }
                        latest(ScannedProduct(code, product))
                    } catch (e: CancellationException) { throw e }
                    catch (_: ProductMissing) { error = "Product not found. You can fill in the details by hand." }
                    catch (_: Exception) { error = "Barcode lookup failed. Check your connection and try again." }
                    finally { searching = false; loading(false) }
                }
            }
        }, enabled = free) { Text("Look up") }
    }
    if (savedProduct != null) {
        OutlinedButton({
            error = null
            latest(ScannedProduct(code))
        }, enabled = free, modifier = Modifier.fillMaxWidth()) {
            Text("Use saved details for ${savedProduct.name}")
        }
    }
    Text(if (settings.enabled) "Scanning stays on this device. Look up sends only the barcode to Open Food Facts."
        else "Online lookups are off. You can still scan and save a barcode.",
        style = MaterialTheme.typography.bodySmall)
    if (error != null) Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
}
