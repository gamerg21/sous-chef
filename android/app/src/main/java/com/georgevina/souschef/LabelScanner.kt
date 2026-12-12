package com.georgevina.souschef

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

internal fun String.labelName(): String = lineSequence().map(String::trim).firstOrNull { it.length > 2 }
    ?.take(120)?.lowercase()?.replace(Regex("""\b\p{L}""")) { it.value.uppercase() }.orEmpty()

// Match the non-AI iOS fallback. Leave any measurements and allergens in
// the review text rather than guessing their meaning from a partial scan.
@Composable
internal fun LabelScanner(close: () -> Unit, apply: (String) -> Unit) {
    val context = LocalContext.current.applicationContext
    val storage = remember(context) { ScanPages(context) }
    var pages by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var review by rememberSaveable { mutableStateOf<String?>(null) }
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
                review = withContext(Dispatchers.IO) { storage.read(pages, product = true).take(1000) }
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
                    apply(review.orEmpty().trim())
                    leave()
                }, enabled = review.orEmpty().any(Char::isLetter)) { Text("Use label") }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            key(review == null) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(if (review == null) "Scan the label" else "Review the label", style = MaterialTheme.typography.headlineMedium)
                    if (review == null) {
                        ScanInput(storage, pages, busy, { pages = it; error = null }, { busy = it }, { error = it }, product = true)
                    } else {
                        Text("Check the text against the package. The first line suggests a food name. We’ll fill empty notes with up to 1,000 characters.")
                        OutlinedTextField(review.orEmpty(), { review = it.take(1000) }, Modifier.fillMaxWidth(),
                            label = { Text("Label text") }, minLines = 5, maxLines = 12)
                        TextButton({ review = null }) { Text("Review photos") }
                    }
                }
            }
        }
    }
}
