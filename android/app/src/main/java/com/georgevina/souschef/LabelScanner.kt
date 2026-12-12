package com.georgevina.souschef

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

internal fun String.labelName(): String = lineSequence().map(String::trim).firstOrNull { it.length > 2 }
    ?.take(120)?.lowercase()?.replace(Regex("""\b\p{L}""")) { it.value.uppercase() }.orEmpty()

@Composable
internal fun LabelScanner(
    storage: ScanPages, model: DeviceModel?, close: () -> Unit, apply: (String, PackageReading) -> Unit
) {
    var pages by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var review by rememberSaveable { mutableStateOf<String?>(null) }
    val source = review?.trim().orEmpty()
    var details by remember(source, model) { mutableStateOf<PackageReading?>(null) }
    var includeNutrition by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(source, model) {
        if (!source.any(Char::isLetter)) return@LaunchedEffect
        delay(600)
        val result = withContext(Dispatchers.Default) { readPackage(source, model) }
        ensureActive()
        details = result
    }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(storage) { withContext(Dispatchers.IO) { storage.prune() } }
    fun leave() {
        storage.clear(pages)
        close()
    }
    fun read() {
        busy = true
        error = null
        scope.launch {
            try {
                review = withContext(Dispatchers.IO) { storage.read(pages, product = true).take(READING_LIMIT) }
            } catch (e: CancellationException) { throw e }
            catch (e: RecipeReadError) { error = e.message }
            catch (_: Exception) { error = "Couldn’t read this label. Try adding a clearer photo." }
            finally { busy = false }
        }
    }
    BackHandler { if (review != null) review = null else leave() }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().imePadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton({ leave() }) { Text("Cancel") }
                if (review == null) Button({ read() }, enabled = pages.isNotEmpty() && !busy) { Text("Read label") }
                else Button({
                    val result = details ?: return@Button
                    apply(source, if (includeNutrition) result else result.copy(nutrition = emptyMap()))
                    leave()
                }, enabled = details != null) { Text("Use label") }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            key(review == null) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(if (review == null) "Scan the label" else "Review the label", style = MaterialTheme.typography.headlineMedium)
                    if (review == null) {
                        ScanInput(storage, pages, busy, { pages = it; error = null }, { busy = it }, { error = it }, product = true)
                    } else {
                        Text("Check the suggestions against the package. Edit the text to read it again. We’ll keep your entries and put up to 1,000 characters in empty notes.")
                        val result = details
                        if (result != null) {
                            PackagePreview(result, includeNutrition) { includeNutrition = it }
                        } else if (source.any(Char::isLetter)) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            TextButton({
                                apply(source, PackageReading(source.labelName()))
                                leave()
                            }) { Text("Use text only") }
                        }
                        OutlinedTextField(review.orEmpty(), { review = it.take(READING_LIMIT) }, Modifier.fillMaxWidth(),
                            label = { Text("Label text") }, minLines = 5, maxLines = 12)
                        TextButton({ review = null }) { Text("Review photos") }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PackagePreview(reading: PackageReading, includeNutrition: Boolean, update: (Boolean) -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (reading.assisted) "Read with Gemini Nano" else "Read from label text",
                style = MaterialTheme.typography.labelMedium)
            Text(reading.name, style = MaterialTheme.typography.titleMedium)
            val line = listOfNotNull(reading.brand.ifBlank { null },
                reading.amount?.let { "${it.amount.inputText()} ${it.unit}" }, reading.category, reading.place?.name)
            if (line.isNotEmpty()) Text(line.joinToString(" · "))
            if (reading.nutrition.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(includeNutrition, role = Role.Checkbox, onValueChange = update),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(includeNutrition, null)
                    Spacer(Modifier.width(10.dp))
                    Text(if (reading.liquid) "Use nutrition per 100 ml" else "Use nutrition per 100 g")
                }
                Text(reading.nutrition.entries.joinToString(" · ") { (key, value) ->
                    "${key.label} ${value.inputText()} ${key.unit}"
                }, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
