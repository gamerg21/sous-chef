package com.georgevina.souschef

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import kotlinx.coroutines.*

internal enum class RecipeInput(val label: String) { Text("Paste text"), Link("From a link"), Scan("Scan"), Ideas("Ideas") }

@Composable
internal fun RecipeImportView(shared: SharedRecipe?, state: KitchenState, kitchen: Kitchen,
                              initial: RecipeInput, close: () -> Unit, saved: (Recipe) -> Unit) {
    RecipeImportFlow(shared, state, initial, kitchen.ideaHistory, kitchen.takeIf { state.serverName != null },
        close, save = { recipe, finish ->
            if (kitchen.state.value.selected == state.selected) {
                kitchen.saveImport(state.selected, recipe, shared?.id) { finish(); saved(recipe) }
            }
        })
}

@Composable
internal fun RecipeImportFlow(shared: SharedRecipe?, state: KitchenState, initial: RecipeInput, history: IdeaHistory,
                              serverKitchen: Kitchen?, close: () -> Unit, save: (Recipe, () -> Unit) -> Unit) {
    val currentKitchen by rememberUpdatedState(state.selected)
    var link by rememberSaveable { mutableStateOf(shared?.link.orEmpty()) }
    var text by rememberSaveable { mutableStateOf(if (shared?.link == null) shared?.text.orEmpty() else "") }
    var mode by rememberSaveable { mutableStateOf(if (shared?.link != null) RecipeInput.Link else initial) }
    val ideas = mode == RecipeInput.Ideas
    val reader = activeDeviceModel()
    val model = if (ideas) reader else null
    var status by remember(model) { mutableStateOf<ModelStatus?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val hasServer = serverKitchen != null
    var deviceChoice by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val checking = model != null && status == null
    val local = !hasServer || (deviceChoice ?: (checking || status == ModelStatus.Available))
    val ready = local && model != null && status == ModelStatus.Available
    LaunchedEffect(model, attempt) {
        if (model != null) status = model.status()
    }
    val settings = LocalContext.current.intelligenceSettings()
    var pantry by remember { mutableStateOf(settings.getBoolean("ideas.usePantry", true)) }
    var serverRequest by rememberSaveable { mutableStateOf("") }
    var deviceRequest by rememberSaveable { mutableStateOf("") }
    val request = if (local) deviceRequest else serverRequest
    var progress by remember { mutableStateOf(IdeaProgress()) }
    var preview by remember { mutableStateOf<IdeaPreview?>(null) }
    val web = mode == RecipeInput.Link
    val scan = mode == RecipeInput.Scan
    val app = LocalContext.current.applicationContext
    val storage = remember(app) { ScanPages(app) }
    var pages by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    LaunchedEffect(storage, scan) { if (scan) withContext(Dispatchers.IO) { storage.prune() } }
    var review by rememberSaveable { mutableStateOf<String?>(null) }
    var guidance by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val photos = LocalPhotos.current
    val cache = LocalContext.current.cacheDir
    val focus = LocalFocusManager.current
    val working = job != null
    val scroll = rememberScrollState()
    LaunchedEffect(working) {
        if (ideas && local && working) scroll.scrollTo(0)
    }
    fun stop() {
        if (ideas && working && !local) error = "Stopped waiting. The provider may still process the request."
        progress = IdeaProgress()
        job?.cancel()
        job = null
    }
    fun leave() {
        if (working) stop()
        else if (!state.busy && !loading) {
            storage.clear(pages)
            close()
        }
    }
    fun start() {
        if (working || state.busy) return
        focus.clearFocus()
        error = null
        val address = link
        val paste = text
        val fromWeb = web
        val fromScan = scan
        val selectedPages = pages
        val selectedIdea = if (ideas && !local) preview ?: return else null
        val device = if (ideas && local) model?.takeIf { ready } ?: return else null
        val preferences = request
        val usePantry = pantry
        val selected = state.selected
        progress = IdeaProgress()
        job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                if (device != null) {
                    val stock = if (usePantry) ideaStock(state.items) else null
                    val idea = device.draftIdea(stock, preferences, history.recent(selected, usePantry)) { next ->
                        // The SDK may publish from another thread or after Stop.
                        launch { progress = next }
                    }
                    ensureActive()
                    if (currentKitchen != selected) return@launch
                    history.remember(selected, usePantry, idea.title)
                    guidance = IDEA_HINT
                    review = RecipeCodec.encode(idea)
                    return@launch
                }
                if (selectedIdea != null) {
                    val idea = requireNotNull(serverKitchen).generateIdea(selectedIdea, preferences)
                    ensureActive()
                    guidance = IDEA_HINT
                    review = RecipeCodec.encode(idea)
                    return@launch
                }
                val parsed = withContext(Dispatchers.IO) {
                    when {
                        fromWeb -> RecipeWeb.fromLink(address, reader)
                        fromScan -> {
                            val source = storage.read(selectedPages)
                            ImportedRecipe(RecipeText.read(source), readingText = source).withDeviceReading(reader)
                        }
                        else -> RecipeImporter.paste(paste).withDeviceReading(reader)
                    }
                }
                var draft = parsed.draft
                var hint = parsed.guidance
                if (fromScan) hint = "Check the scanned amounts, units and steps. $hint".trim()
                if (fromWeb && parsed.image != null && photos != null) {
                    try {
                        val digest = withContext(Dispatchers.IO) {
                            val bytes = RecipeWeb.photo(parsed.image)
                            val jpeg = PhotoCodec.fromStream(bytes.inputStream(), cache)
                            ensureActive()
                            photos.stage(jpeg)
                        }
                        draft = draft.copy(photo = digest)
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { hint = "The photo was unavailable. $hint".trim() }
                }
                ensureActive()
                guidance = hint
                review = RecipeCodec.encode(draft)
            } catch (e: CancellationException) { throw e }
            catch (_: LinkageError) { error = "Scanning is unavailable on this device. Paste the recipe text instead." }
            catch (e: RecipeReadError) { error = e.message }
            catch (e: Exception) {
                ensureActive()
                error = if (device != null) modelMessage(e) else if (selectedIdea != null) ideaError(e)
                    else "Couldn’t read this recipe. Try just the title, ingredients and steps."
            }
            finally { if (isActive) job = null }
        }
        job?.start()
    }

    val draft = remember(review) { review?.let(RecipeCodec::decode) }
    if (draft != null) {
        RecipeEditor(draft, state, { review = null }, importHint = guidance) { result ->
            save(result) { storage.clear(pages) }
        }
        return
    }
    BackHandler { leave() }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton({ leave() }, enabled = !state.busy && !loading) {
                    Text(if (working) "Stop" else if (shared != null) "Dismiss" else "Cancel")
                }
                Spacer(Modifier.weight(1f))
                Text(state.kitchenLabel,
                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
            }
            Column(Modifier.weight(1f).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(if (ideas) "Recipe ideas" else if (shared == null) "Import recipe" else "Shared recipe",
                    style = MaterialTheme.typography.headlineLarge, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold)
                if (initial != RecipeInput.Ideas) Row(Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RecipeInput.entries.forEach { choice ->
                        if (choice == RecipeInput.Ideas && shared != null) return@forEach
                        FilterChip(mode == choice, { if (mode != choice) preview = null; mode = choice; error = null }, { Text(choice.label) },
                            enabled = !working && !loading)
                    }
                }
                if (ideas && local && working) {
                    IdeaPreviewCard(progress)
                } else if (ideas) {
                    if (hasServer) IdeaOptions("On device", "Your server", local, !working) { choice ->
                        if (choice != local) {
                            error = null
                            preview = null
                        }
                        deviceChoice = choice
                    }
                    if (local) {
                        DeviceIdeaPanel(status, model != null, pantry, if (pantry) ideaStock(state.items).size else 0,
                            change = {
                                pantry = it
                                settings.edit { putBoolean("ideas.usePantry", it) }
                                error = null
                            }, check = { deviceChoice = true; status = null; attempt++ })
                    } else {
                        IdeaProvider(requireNotNull(serverKitchen), state, working, { preview = it }, { error = null })
                    }
                    if (!local || ready) key(local) {
                        IdeaInput(state.selected, request, working, !local || pantry, {
                            if (local) deviceRequest = it else serverRequest = it
                            error = null
                        }, { error = it })
                    }
                } else if (scan) {
                    ScanInput(storage, pages, working || loading, { pages = it; error = null },
                        { loading = it }, { error = it })
                } else if (web) {
                    Text("Open a public recipe page to bring in its ingredients, steps and photo. You can edit everything before saving.")
                    OutlinedTextField(link, {
                        if (it.length > 4096) error = "This link is too long."
                        else { link = it; error = null }
                    }, Modifier.fillMaxWidth(),
                        label = { Text("Recipe link") }, singleLine = true, enabled = !working,
                        placeholder = { Text("https://…") }, shape = RoundedCornerShape(16.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                } else {
                    Text("Include the title, ingredients and steps. Recipe JSON works too. Text is read on this device.")
                    OutlinedTextField(text, {
                        if (it.length > MAX_RECIPE_INPUT) error = "Shorten this recipe to 50,000 characters."
                        else { text = it; error = null }
                    }, Modifier.fillMaxWidth(),
                        label = { Text("Recipe text") }, minLines = 7, maxLines = 14, enabled = !working,
                        shape = RoundedCornerShape(16.dp),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
                }
                val message = when {
                    state.error -> "Couldn’t access your kitchen. Close this import and retry."
                    web && link.length > 4096 -> "This link is too long."
                    else -> error
                }
                if (message != null) Text(message, color = MaterialTheme.colorScheme.error)
                if (loading || (working && !(ideas && local))) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            Button({ if (working) stop() else start() },
                enabled = working || (!state.busy && !state.error && !loading &&
                    if (ideas) (if (local) ready else preview != null) else if (scan) pages.isNotEmpty() else if (web) link.isNotBlank() && link.length <= 4096 else text.isNotBlank() && text.length <= MAX_RECIPE_INPUT),
                modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp).heightIn(min = 52.dp)) {
                Text(if (ideas && working) "Drafting…  Stop" else if (ideas) "Suggest a recipe"
                    else if (working) "Stop reading" else if (scan) "Read recipe" else if (web) "Import from link" else "Review recipe")
            }
        }
    }
}
