package com.georgevina.souschef

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*

internal class CommunityAction(private val scope: CoroutineScope) {
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: CommunityProblem) { error = e.reason }
            catch (_: Exception) { error = "Couldn’t confirm the change. Check your connection and try again." }
            finally { busy = false }
        }
    }
}

@Composable
internal fun rememberAction(): CommunityAction {
    val scope = rememberCoroutineScope()
    return remember(scope) { CommunityAction(scope) }
}

@Composable
internal fun LikeButton(social: CommunitySocial, row: Publication, changed: (Publication) -> Unit) {
    val action = rememberAction()
    Column {
        TextButton({ action.run { changed(social.like(row)) } }, enabled = !action.busy) {
            Icon(if (row.liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, null)
            Spacer(Modifier.width(6.dp))
            Text(if (row.liked) "Unlike" else "Like")
        }
        action.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
internal fun FollowButton(social: CommunitySocial, cook: PublicCook, changed: (PublicCook) -> Unit) {
    if (cook.own || cook.id == social.viewer) return
    val action = rememberAction()
    Column {
        OutlinedButton({ action.run { changed(social.follow(cook, !cook.followed)) } }, enabled = !action.busy) {
            Text(if (cook.followed) "Unfollow" else "Follow")
        }
        action.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
internal fun RatingCard(social: CommunitySocial, data: PublishedRecipe, changed: (PublishedRecipe) -> Unit) {
    val viewer = data.viewer ?: return
    if (viewer.own || data.listing.author.id == social.viewer) return
    var edit by rememberSaveable { mutableStateOf(false) }
    val made = viewer.made
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (made != null) {
                Text("You made this · ${made.rating} of 5 stars", style = MaterialTheme.typography.titleMedium)
                if (made.tip.isNotBlank()) Text(made.tip)
            } else Text("Rate this recipe and leave a tip for the next cook.")
            Button({ edit = true }) { Text(if (made == null) "I made this" else "Edit your rating") }
        }
    }
    if (edit) RatingDialog(made, { edit = false }) {
        val updated = social.rate(data, it)
        edit = false
        changed(updated)
    }
}

@Composable
private fun RatingDialog(existing: Made?, close: () -> Unit, submit: suspend (Made?) -> Unit) {
    var stars by rememberSaveable { mutableIntStateOf(existing?.rating ?: 0) }
    var tip by rememberSaveable { mutableStateOf(existing?.tip.orEmpty()) }
    var confirm by remember { mutableStateOf(false) }
    val action = rememberAction()
    Dialog(onDismissRequest = { if (!action.busy) close() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.widthIn(max = 490.dp).fillMaxWidth().padding(12.dp), shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (existing == null) "I made this" else "Edit your rating", style = MaterialTheme.typography.titleLarge)
                Text("How did it turn out?")
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    for (n in 1..5) IconButton({ stars = n },
                        Modifier.semantics { selected = stars == n }, enabled = !action.busy) {
                        Icon(Icons.Filled.Star,
                            "$n of 5 stars", tint = if (n <= stars) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
                    }
                }
                Text(listOf("Tap a star to rate", "Wouldn’t make it again", "Not for me",
                    "It was fine", "Really good", "Loved it")[stars])
                OutlinedTextField(tip, { if (it.characters() <= 280) tip = it }, Modifier.fillMaxWidth(),
                    enabled = !action.busy, minLines = 3, maxLines = 8, label = { Text("Share a tip (optional)") },
                    supportingText = { Text("${tip.characters()} of 280") })
                Text("Your rating and tip are public and show your Community name. Follow the Community guidelines.")
                if (existing != null) TextButton({ confirm = true }, enabled = !action.busy) {
                    Text("Remove my rating", color = MaterialTheme.colorScheme.error)
                }
                if (action.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                action.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button({ action.run { submit(Made(stars, tip.trim())) } }, Modifier.fillMaxWidth(),
                    enabled = stars in 1..5 && !action.busy) {
                    Text(if (existing == null) "Post rating" else "Save rating")
                }
                TextButton(close, enabled = !action.busy) { Text("Cancel") }
            }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("Remove your rating?") },
        text = { Text("Your rating and tip will be removed from this recipe.") },
        confirmButton = {
            TextButton({ confirm = false; action.run { submit(null) } }) {
                Text("Remove rating", color = MaterialTheme.colorScheme.error)
            }
        }, dismissButton = { TextButton({ confirm = false }) { Text("Keep rating") } })
}

@Composable
internal fun CookingTips(client: CommunityClient, data: PublishedRecipe, blocked: Map<String, String>,
                         reported: Set<String>, byCook: (String) -> Unit, report: (PublicTip) -> Unit,
                         block: (PublicCook) -> Unit) {
    val action = rememberAction()
    var expanded by remember { mutableStateOf(false) }
    var extra by remember { mutableStateOf(emptyList<PublicTip>()) }
    var cursor by remember { mutableStateOf<String?>(null) }
    var more by remember { mutableStateOf(data.tips.size >= 20) }
    val all = remember(data.tips, extra, blocked, reported) {
        (data.tips + extra).filter {
            it.text.isNotBlank() && it.author.id !in blocked && it.id !in reported && !CommunityContent.hidden(it)
        }.distinctBy { it.id.ifBlank { it.author.id } }
    }
    val collapsed = !expanded && all.size > 3
    if (all.isEmpty() && !more) return
    SectionTitle("Cooking tips")
    for (tip in if (expanded) all else all.take(3)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ byCook(tip.author.id) }, Modifier.weight(1f)) { Text(tip.author.name) }
                    Text("★ ${tip.rating}")
                }
                Text(tip.text)
                if (!tip.author.own && tip.author.id != client.social?.viewer) {
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        if (tip.id.isNotBlank()) TextButton({ report(tip) }) { Text("Report tip") }
                        TextButton({ block(tip.author) }) { Text("Block cook") }
                    }
                }
            }
        }
    }
    if (collapsed || more) OutlinedButton({
        expanded = true
        if (!collapsed) action.run {
            val page = client.tips(data.listing.id, cursor)
            extra = extra + page.tips
            cursor = page.cursor
            more = cursor != null
        }
    }, enabled = !action.busy) { Text("Show more tips") }
    action.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}
