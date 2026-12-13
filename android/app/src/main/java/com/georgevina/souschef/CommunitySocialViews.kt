package com.georgevina.souschef

import android.text.format.DateUtils
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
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
internal fun LikeButton(actions: CommunityReactions, original: Publication, compact: Boolean = false) {
    val row = actions.listing(original)
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    TextButton({
        if (actions.like(row) != null) haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
    }, enabled = !actions.liking(row.id), contentPadding = PaddingValues(horizontal = if (compact) 4.dp else 12.dp),
        modifier = Modifier.heightIn(min = 48.dp).semantics {
            selected = row.liked
            contentDescription = if (row.liked) "Unlike ${row.title}" else "Like ${row.title}"
            stateDescription = if (row.likes == 1) "1 like" else "${row.likes} likes"
        }) {
        Icon(if (row.liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, null,
            Modifier.size(if (compact) 18.dp else 22.dp),
            tint = if (row.liked) MaterialTheme.colorScheme.error else LocalContentColor.current)
        Spacer(Modifier.width(5.dp))
        if (!compact) {
            Text(if (row.liked) "Unlike" else "Like")
            Spacer(Modifier.width(6.dp))
        }
        Text(row.likes.toString(), style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun FollowButton(actions: CommunityReactions, original: PublicCook, fromProfile: Boolean = false) {
    if (original.own || original.id == actions.viewer) return
    val cook = actions.profile(original)
    OutlinedButton({ actions.follow(cook, fromProfile) }, enabled = !actions.following(cook.id),
        modifier = Modifier.semantics {
            selected = cook.followed
            contentDescription = if (cook.followed) "Unfollow ${cook.name}" else "Follow ${cook.name}"
        }) {
        Text(if (cook.followed) "Unfollow" else "Follow")
    }
}

@Composable
internal fun ReactionMessages(actions: CommunityReactions, kitchen: Kitchen, server: ServerCommunity?) {
    var login by rememberSaveable { mutableStateOf(false) }
    if (login && server == null && actions.viewer == null) AccountDialog(kitchen.community) { login = false }
    if (actions.prompt) AlertDialog(onDismissRequest = { actions.prompt = false },
        title = { Text(if (server == null) "Join in with a Community account" else "Connect on your server") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (server == null) Text("Sign in to like recipes, follow cooks and share how a recipe turned out. You can browse and save recipes as a guest.")
                else {
                    Text("Open Community on your kitchen server’s website and choose Connect. Then return here and refresh your account.")
                    Text(server.host, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        confirmButton = { TextButton({ actions.prompt = false; login = server == null }) {
            Text(if (server == null) "Continue to sign in" else "OK")
        } },
        dismissButton = { TextButton({ actions.prompt = false }) { Text("Not now") } })
    actions.notice?.let { message ->
        AlertDialog(onDismissRequest = { actions.notice = null }, title = { Text("Community") },
            text = { Text(message) }, confirmButton = { TextButton({ actions.notice = null }) { Text("OK") } })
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
                TrailingDetailRow(leading = {
                    Text("You made this", style = MaterialTheme.typography.titleMedium)
                }, trailing = { RatingStars(made.rating.toDouble()) })
                if (made.tip.isNotBlank()) Text(made.tip)
            } else Text("Rate this recipe and leave a tip for the next cook.")
            Button({ edit = true }) { Text(if (made == null) "I made this" else "Edit your rating") }
        }
    }
    if (edit) RatingDialog(data.listing.title, made, { edit = false }) {
        val updated = social.rate(data, it)
        edit = false
        changed(updated)
    }
}

@Composable
private fun RatingDialog(title: String, existing: Made?, close: () -> Unit, submit: suspend (Made?) -> Unit) {
    var stars by rememberSaveable { mutableIntStateOf(existing?.rating ?: 0) }
    var tip by rememberSaveable { mutableStateOf(existing?.tip.orEmpty()) }
    var confirm by remember { mutableStateOf(false) }
    val action = rememberAction()
    Dialog(onDismissRequest = { if (!action.busy) close() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.widthIn(max = 490.dp).fillMaxWidth().padding(12.dp), shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (existing == null) "I made this" else "Edit your rating", style = MaterialTheme.typography.titleLarge)
                Text("How did it turn out?")
                StarRatingPicker(stars, !action.busy) { stars = it }
                Text(listOf("Tap a star to rate", "Wouldn’t make it again", "Not for me",
                    "It was fine", "Really good", "Loved it")[stars],
                    Modifier.align(Alignment.CenterHorizontally), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(tip, { tip = limitedTip(it) }, Modifier.fillMaxWidth(),
                    enabled = !action.busy, minLines = 3, maxLines = 8, label = { Text("Share a tip (optional)") },
                    supportingText = {
                        val count = tip.characters()
                        Text("$count/280", Modifier.clearAndSetSemantics {
                            contentDescription = "$count of 280 characters"
                        }, color = if (count == 280) MaterialTheme.colorScheme.primary else LocalContentColor.current)
                    })
                Text("Your rating and tip are public and show your Community name. Follow the Community guidelines.")
                if (existing != null) TextButton({ confirm = true }, enabled = !action.busy) {
                    Text("Remove my rating", color = MaterialTheme.colorScheme.error)
                }
                if (action.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                action.error?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.error) }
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
        text = {
            Text("Your rating and tip for $title will be removed from Community.",
                Modifier.verticalScroll(rememberScrollState()))
        },
        confirmButton = {
            TextButton({ confirm = false; action.run { submit(null) } }) {
                Text("Remove rating", color = MaterialTheme.colorScheme.error)
            }
        }, dismissButton = { TextButton({ confirm = false }) { Text("Keep rating") } })
}

@OptIn(ExperimentalLayoutApi::class)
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
    val now = System.currentTimeMillis()
    for (tip in if (expanded) all else all.take(3)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                TrailingDetailRow(leading = {
                    TextButton({ byCook(tip.author.id) }) { Text(tip.author.name) }
                }, trailing = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        RatingStars(tip.rating.toDouble())
                        tip.createdAtMillis?.let { time ->
                            val age = if (now - time in 0L until DateUtils.MINUTE_IN_MILLIS) "Just now"
                                else DateUtils.getRelativeTimeSpanString(time, now, DateUtils.MINUTE_IN_MILLIS).toString()
                            Text(age, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                })
                Text(tip.text)
                if (!tip.author.own && tip.author.id != client.social?.viewer) {
                    FlowRow {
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
