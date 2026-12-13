package com.georgevina.souschef

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KitchenAssistantScreen(state: KitchenState, today: LocalDate,
    apply: (KitchenReview, () -> Unit, () -> Unit) -> Unit, close: () -> Unit, open: (Recipe) -> Unit,
    idea: (() -> Unit)? = null, initial: KitchenFeature = KitchenFeature.ADD_GROCERIES,
    initialSearch: String = "") {
    var action by rememberSaveable { mutableStateOf(requireNotNull(initial.action)) }
    var place by rememberSaveable { mutableStateOf(initial.place) }
    var days by rememberSaveable { mutableIntStateOf(3) }
    var search by rememberSaveable { mutableStateOf(initialSearch) }
    var groceries by rememberSaveable { mutableStateOf("") }
    var purchase by rememberSaveable { mutableStateOf("") }
    var depleted by rememberSaveable { mutableStateOf("") }
    val draft = when (action) {
        KitchenAction.Add -> groceries
        KitchenAction.Check -> purchase
        else -> depleted
    }
    fun updateDraft(value: String) {
        when (action) {
            KitchenAction.Add -> groceries = value
            KitchenAction.Check -> purchase = value
            else -> depleted = value
        }
    }
    // Never restore a confirmation after recreation. Keep the editable text.
    var review by remember { mutableStateOf<KitchenReview?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    fun back() {
        if (review != null) review = null else close()
    }
    BackHandler { if (!state.busy) back() }
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Kitchen assistant", style = MaterialTheme.typography.headlineSmall,
                    fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold)
                Text(state.kitchenLabel, color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelMedium)
            }
            TextButton(::back, enabled = !state.busy) { Text(if (review == null) "Done" else "Edit") }
        }
        val pending = review
        if (pending != null) {
            ActionReview(state, today, action, pending) {
                apply(pending, {
                    review = null
                    message = "Saved to this kitchen."
                    updateDraft("")
                }, {
                    review = null
                    message = "Couldn’t save. Check your kitchen and review again."
                })
            }
            return@Column
        }
        key(action) {
            LazyColumn(Modifier.widthIn(max = 680.dp).fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        KitchenAction.entries.forEach { option ->
                            FilterChip(action == option, {
                                focus.clearFocus()
                                action = option
                                message = null
                            }, { Text(option.title) })
                        }
                        if (idea != null) AssistChip(idea, { Text("Recipe ideas") }, enabled = !state.busy && !state.error)
                    }
                }
                when (action) {
                    KitchenAction.Add, KitchenAction.Check, KitchenAction.Empty -> item {
                        ActionInput(action, state.selected, draft, message, !state.busy && !state.error,
                            update = { updateDraft(it); message = null }, report = { message = it }) {
                            focus.clearFocus()
                            review = state.reviewAction(action, draft, today)
                            message = if (review == null) "Enter between 1 and $MAX_GROCERIES foods." else null
                        }
                    }
                    KitchenAction.Find -> {
                        item {
                            ActionInput(action, state.selected, search, message, !state.busy && !state.error,
                                update = { search = it; message = null }, report = { message = it }, submit = null)
                        }
                        val term = search.trim().trimEnd('.', '?', '!').trimEnd()
                        val matches = state.recipes.filter { it.matches(term) }
                            .sortedWith(compareByDescending<Recipe> { it.favorited }.thenBy { it.title.lowercase() })
                        if (term.isNotBlank()) {
                            val pantry = pantryRows(state.items, term, null, false, PantrySort.Expiry, today, days)
                            val shopping = ShoppingList(state.items).open.filter {
                                it.name.contains(term, true) || it.category.contains(term, true)
                            }
                            if (pantry.isNotEmpty()) {
                                item { SectionTitle("In the pantry") }
                                items(pantry, key = { "stock-${it.id}" }) { Text(it.description()) }
                            }
                            if (shopping.isNotEmpty()) {
                                item { SectionTitle("Still to buy") }
                                items(shopping, key = { "shop-${it.id}" }) { Text(it.description()) }
                            }
                            if (pantry.isNotEmpty() || shopping.isNotEmpty()) item { SectionTitle("Saved recipes") }
                        }
                        if (matches.isEmpty()) item { Text("No matching saved recipes.") }
                        items(matches, key = { it.id }) { recipe ->
                            OutlinedButton({ open(recipe) }, Modifier.fillMaxWidth()) {
                                Text(recipe.title + " · " + state.plans.getValue(recipe.id).label)
                            }
                        }
                    }
                    else -> kitchenAnswer(state, today, action, place, days, { place = it }, { days = it }, open)
                }
            }
        }
    }
}

@Composable
private fun ActionInput(action: KitchenAction, selected: String, draft: String, message: String?, ready: Boolean,
                        update: (String) -> Unit, report: (String) -> Unit, submit: (() -> Unit)?) {
    val prompt = when (action) {
        KitchenAction.Add -> "Which groceries?"
        KitchenAction.Check -> "What did you buy?"
        KitchenAction.Find -> "Title, tag or ingredient"
        else -> "What did you run out of?"
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        Text(when (action) {
            KitchenAction.Add -> "Separate foods with commas, line breaks or “and”. Try “milk, eggs and 2 loaves of bread”."
            KitchenAction.Find -> "Search your kitchen. Choose a recipe to cook or add missing ingredients to your list."
            KitchenAction.Check -> "Enter one food to check off every matching item on your list."
            else -> "Enter one food to mark its batches as used up and put it on your shopping list."
        })
        OutlinedTextField(draft, {
            if (it.length <= MAX_COMMAND_LENGTH) update(it) else report("Try a shorter list.")
        }, Modifier.fillMaxWidth(), label = { Text(prompt) }, minLines = 2, maxLines = 5)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SpeakInput(selected, prompt, ready, MAX_COMMAND_LENGTH, update, report)
            if (submit != null) Button(submit, enabled = ready && draft.isNotBlank()) { Text("Review") }
        }
        Text("Speak uses your device’s speech service, which may go online. You can type offline.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ColumnScope.ActionReview(state: KitchenState, today: LocalDate, action: KitchenAction,
                                      plan: KitchenReview, save: () -> Unit) {
    val stale = state.selected != plan.kitchen || plan.before != state.items || plan.day != today
    val blocked = state.awaitingReceipt
    LazyColumn(Modifier.widthIn(max = 680.dp).weight(1f).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
        if (plan.emptied.isNotEmpty()) {
            item { SectionTitle("Mark used up") }
            items(plan.emptied) { Text(it.description()) }
            item { Text("Batches stay in the pantry at zero. Past-date items won’t count toward waste or usage.") }
        } else if (action == KitchenAction.Empty) {
            item { Text("No single pantry food matched. Your stock will stay the same.") }
        }
        if (plan.checks.isNotEmpty()) {
            item { SectionTitle("Check off") }
            items(plan.checks) { Text(it.description()) }
        } else if (action == KitchenAction.Check) {
            item { Text("No single food matched your open list. Try the full name.") }
        }
        if (plan.additions.isNotEmpty()) {
            item { SectionTitle("Add to shopping list") }
            items(plan.additions) { Text(it.description()) }
        }
        if (plan.skipped.isNotEmpty()) {
            item { SectionTitle("Already listed") }
            items(plan.skipped) { Text(it) }
        }
    }
    if (stale || blocked) Text(if (stale) "Your kitchen changed. Edit and review again."
        else "Sync this household before saving more changes.", color = MaterialTheme.colorScheme.error)
    if (plan.changes > 0) Button(save, enabled = !stale && !blocked && !state.busy && !state.error,
        modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(vertical = 10.dp)) {
        Text("Confirm changes")
    }
}

private fun Food.description() = listOfNotNull(name, amount.takeIf { it.isNotBlank() },
    if (shopping) category.takeIf { it.isNotBlank() } else place.name,
    expires?.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))).joinToString(" · ")

@OptIn(ExperimentalLayoutApi::class)
private fun androidx.compose.foundation.lazy.LazyListScope.kitchenAnswer(state: KitchenState, today: LocalDate,
    action: KitchenAction, place: Place?, days: Int, choose: (Place?) -> Unit, window: (Int) -> Unit, open: (Recipe) -> Unit) {
    val ideas = if (action == KitchenAction.Suggest) state.recipeIdeas(today) else emptyList()
    val rows = when (action) {
        KitchenAction.Stock -> state.onHand(place)
        KitchenAction.Soon -> state.items.expiring(today, days)
        KitchenAction.List -> ShoppingList(state.items).open
        else -> emptyList()
    }
    if (action == KitchenAction.Stock) item {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (listOf(null) + Place.entries).forEach { p ->
                FilterChip(place == p, { choose(p) }, { Text(p?.name ?: "All") })
            }
        }
    }
    if (action == KitchenAction.Soon) item {
        Text(if (days == 1) "Through tomorrow" else "Through the next $days days")
        Slider(days.toFloat(), { window(kotlin.math.round(it).toInt()) }, valueRange = 1f..30f, steps = 28)
    }
    if (ideas.isEmpty() && rows.isEmpty()) item {
        Text(when (action) {
            KitchenAction.Suggest -> "No saved recipes match what’s on hand."
            KitchenAction.List -> "Nothing left to buy."
            KitchenAction.Soon -> "Nothing is due in this window."
            else -> "Nothing on hand here."
        })
    } else {
        item {
            val names = rows.map { (it.amount + " " + it.name).trim() }
            ReadAloud(when (action) {
                KitchenAction.Suggest -> ideas.spokenIdeas()
                KitchenAction.List -> "Still to buy, ${spokenList(names, 8)}."
                KitchenAction.Soon -> "Use these soon, ${spokenList(names)}."
                else -> "You have ${spokenList(names)}."
            })
        }
        items(ideas) { idea ->
            OutlinedButton({ open(idea.recipe) }) { Text(idea.recipe.title + " · " + idea.plan.label) }
            if (idea.plan.missing.isNotEmpty()) Text("Missing " + spokenList(idea.plan.missing.map { it.name }))
            if (idea.soon.isNotEmpty()) Text("Use soon · " + spokenList(idea.soon.map { it.name }.distinct()))
        }
        items(rows, key = { it.id }) { Text(it.description()) }
    }
}

@Composable
private fun ReadAloud(text: String) {
    val context = LocalContext.current.applicationContext
    var requested by remember(text) { mutableStateOf(false) }
    var failed by remember(text) { mutableStateOf(false) }
    if (requested) {
        var status by remember { mutableStateOf<Int?>(null) }
        val engine = remember { TextToSpeech(context) { status = it } }
        DisposableEffect(engine) {
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) { requested = false }
                @Deprecated("Called by older speech engines")
                override fun onError(utteranceId: String?) { failed = true; requested = false }
            })
            onDispose {
                engine.setOnUtteranceProgressListener(null)
                engine.stop()
                engine.shutdown()
            }
        }
        LifecycleResumeEffect(engine) {
            onPauseOrDispose { requested = false }
        }
        LaunchedEffect(status, text) {
            if (status == null) return@LaunchedEffect
            val voice = if (status == TextToSpeech.SUCCESS) engine.voices?.firstOrNull {
                it.locale.language == "en" && !it.isNetworkConnectionRequired &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
            } else null
            if (voice == null || engine.setVoice(voice) != TextToSpeech.SUCCESS ||
                engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "kitchen") != TextToSpeech.SUCCESS) {
                failed = true
                requested = false
            }
        }
    }
    OutlinedButton({ failed = false; requested = !requested }) { Text(if (requested) "Stop reading" else "Read aloud") }
    if (failed) Text("No offline English voice available. You can read the list below.")
}

@Composable
internal fun SpeakInput(selected: String, prompt: String, ready: Boolean, limit: Int,
                        update: (String) -> Unit, report: (String) -> Unit) {
    var listeningIn by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val requested = listeningIn
        listeningIn = null
        if (requested == selected && result.resultCode == Activity.RESULT_OK) {
            val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
            if (text.isNullOrEmpty()) report("Nothing heard. Try again or type below.")
            else if (text.length > limit) report("Try a shorter request.")
            else update(text)
        }
    }

    OutlinedButton({
        listeningIn = selected
        try {
            launcher.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                .putExtra(RecognizerIntent.EXTRA_PROMPT, prompt))
        } catch (_: android.content.ActivityNotFoundException) {
            listeningIn = null
            report("No speech service found. Type instead.")
        } catch (_: SecurityException) {
            listeningIn = null
            report("Speech is unavailable. You can still type.")
        }
    }, enabled = ready) { Text("Speak") }
}
