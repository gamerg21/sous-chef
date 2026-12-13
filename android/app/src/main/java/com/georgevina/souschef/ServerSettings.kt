package com.georgevina.souschef

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

@Composable
internal fun ServerSettings(state: KitchenState, server: ServerStatus, kitchen: Kitchen? = null,
                            embedded: Boolean = false, send: (ServerCommand) -> Unit) {
    if (state.selected.startsWith("household-")) {
        Column(if (embedded) Modifier else Modifier.verticalScroll(rememberScrollState()).padding(bottom = 20.dp)) {
            Text("Return to your local kitchen before connecting a companion server. Your iCloud household stays separate.")
        }
        return
    }
    val scope = listOf(state.selected, server.host, server.email, server.selected?.id)
    var sync by remember(scope) { mutableStateOf(false) }
    var disconnect by remember(scope) { mutableStateOf(false) }
    var background by remember(scope, server.automatic) { mutableStateOf(false) }
    var enable by remember(scope) { mutableStateOf(false) }
    val ready = server.loaded && !state.busy && !server.syncing && server.importReview == null
    val controls = ready && !state.error && state.serverCook == ServerCookState.None
    val canSend = controls && !state.checkoutPending && !state.amountPending && !state.recipePending
    val canSwitch = controls && state.session?.keep != true
    val frame = if (embedded) Modifier.fillMaxWidth()
        else Modifier.imePadding().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)
    Column(frame,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!server.loaded || server.syncing) LinearProgressIndicator(Modifier.fillMaxWidth())
        server.message?.let { Text(it, color = if (server.needsAttention) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.primary) }
        if (kitchen != null && state.selected.startsWith("server-")) SyncChanges(kitchen, state, server = true)
        if (server.host != null) {
            if (!embedded) SectionTitle(server.selected?.name ?: "Server kitchen")
            if (server.host.startsWith("http://")) {
                Text("Unencrypted connection · ${server.host}", color = MaterialTheme.colorScheme.error)
            } else if (!embedded) Text(server.host)
            Text(listOfNotNull(server.email, server.selected?.role).joinToString(" · "))
            server.refreshed?.let {
                Text("Last download " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)))
            }
            Text("${state.items.count { !it.shopping }} pantry items · ${state.recipes.size} recipes · " +
                "${state.items.count { it.shopping && !it.checked }} to buy · ${state.meals.size} planned meals")
            server.selected?.let { home ->
                Row(Modifier.fillMaxWidth().toggleable(server.automatic, enabled = canSwitch, role = Role.Switch) { on ->
                    if (on) enable = true else send(ServerCommand.Automatic(home.id, false))
                }, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Sync automatically", Modifier.weight(1f))
                    Switch(server.automatic, onCheckedChange = null, enabled = canSwitch)
                }
                if (server.automatic && server.host.startsWith("https://")) {
                    Row(Modifier.fillMaxWidth().toggleable(server.background, enabled = canSwitch, role = Role.Switch) { on ->
                        if (on) background = true else send(ServerCommand.Automatic(home.id, true))
                    }, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("Sync in background", Modifier.weight(1f))
                        Switch(server.background, onCheckedChange = null, enabled = canSwitch)
                    }
                }
                Text(when {
                    state.checkoutPending -> "Pull down or refresh to check the shopping list. Review purchases in Sync and Storage before sending changes."
                    state.amountPending -> "Pull down or refresh to check household amounts without sending your edits."
                    state.recipePending -> "Pull down or refresh to check household recipes without sending your edits."
                    state.session?.showing == false -> "While cooking is paused, pull down to download changes. Sync now also sends your edits and deletions."
                    server.background -> "Syncs after edits and periodically while you’re away. Pull down to sync now."
                    server.automatic -> "Syncs when you open this kitchen and after edits. Pull down to sync now."
                    else -> "Pull down or refresh to download changes. Sync now also sends your edits and deletions."
                }, style = MaterialTheme.typography.bodyMedium)
            }
            if (server.selected != null) Button({ sync = true }, Modifier.fillMaxWidth(), enabled = canSend) { Text("Sync now") }
            OutlinedButton({ send(ServerCommand.Refresh) }, Modifier.fillMaxWidth(), enabled = ready) { Text("Refresh from server") }
            if (!embedded && server.selected != null) OutlinedButton({ send(ServerCommand.ReviewImport) },
                Modifier.fillMaxWidth(), enabled = canSwitch) { Text("Import local kitchen") }
            ServerKitchenList(kitchen, state, server, controls, send)
        } else if (server.loaded && !server.damaged) {
            if (embedded) Text("Sign in again through Companion server. Your offline kitchen is still on this phone.")
            else key(state.selected) {
                val reconnect = state.selected.startsWith("server-")
                if (reconnect) SectionTitle("Reconnect to ${state.serverName ?: "your kitchen"}")
                ServerSignIn(ready, reconnect, send)
            }
        }
        if (server.host != null || server.damaged || state.selected.startsWith("server-")) {
            TextButton({ disconnect = true }, enabled = ready && (state.session?.keep != true || state.serverCook != ServerCookState.None)) { Text("Disconnect", color = MaterialTheme.colorScheme.error) }
        }
    }
    if (enable && server.selected != null) AlertDialog(onDismissRequest = { enable = false },
        title = { Text("Sync ${server.selected.name} automatically?") },
        text = { Text("Send existing offline changes and future edits, including photos and deletions, to this kitchen while the app is open. Other members will see them. Disconnecting turns this off.") },
        confirmButton = {
            TextButton({ enable = false; send(ServerCommand.Automatic(server.selected.id, true)) }, enabled = canSwitch) {
                Text("Turn on sync")
            }
        }, dismissButton = { TextButton({ enable = false }) { Text("Cancel") } })
    if (background && server.automatic && server.selected != null && server.host?.startsWith("https://") == true)
        AlertDialog(onDismissRequest = { background = false },
            title = { Text("Sync ${server.selected.name} in the background?") },
            text = { Text("While this kitchen is selected, download changes and send offline edits, photos and deletions even when Sous Chef is closed. Other members will see your changes. This can use mobile data. Android controls when sync runs.") },
            confirmButton = {
                TextButton({ background = false; send(ServerCommand.Automatic(server.selected.id, true, background = true)) },
                    enabled = canSwitch) { Text("Allow background sync") }
            }, dismissButton = { TextButton({ background = false }) { Text("Cancel") } })
    if (sync && server.selected != null) AlertDialog(onDismissRequest = { sync = false },
        title = { Text("Sync with ${server.selected.name}?") },
        text = { Text("Send offline changes, including photos and deletions, to this shared kitchen and download the latest changes. Other members can see each batch as it arrives, even if a later batch fails.") },
        confirmButton = {
            TextButton({ sync = false; send(ServerCommand.Sync) }, enabled = canSend) { Text("Send changes") }
        }, dismissButton = { TextButton({ sync = false }) { Text("Cancel") } })
    if (disconnect) AlertDialog(onDismissRequest = { disconnect = false },
        title = { Text("Disconnect server?") },
        text = { Text("Return to your local kitchen and forget this session. Sign in again to reopen your offline server copies. Nothing on the server will be deleted.") },
        confirmButton = {
            TextButton({ disconnect = false; send(ServerCommand.Disconnect) }, enabled = ready) { Text("Disconnect server") }
        }, dismissButton = { TextButton({ disconnect = false }) { Text("Cancel") } })
}

@Composable
private fun ServerSignIn(ready: Boolean, reconnect: Boolean, send: (ServerCommand) -> Unit) {
    var address by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var create by rememberSaveable { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current
    var review by remember(address, email, password, create, name, ready) { mutableStateOf<String?>(null) }
    fun connect(approved: String?) {
        review = null
        send(ServerCommand.Connect(address, email, password, create, name, approved))
        password = ""
    }
    review?.let { base ->
        AlertDialog(onDismissRequest = { review = null },
            title = { Text("Use unencrypted HTTP?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(base, style = MaterialTheme.typography.titleSmall)
                    Text("Anyone able to monitor this connection could read your password, session and kitchen data or change the response.")
                    Text("Use HTTPS whenever possible. Only continue on a trusted private network. This applies to all requests, including automatic sync, until you disconnect or your session ends.")
                }
            },
            confirmButton = {
                TextButton({ connect(base) }, enabled = ready) { Text("Use local HTTP") }
            },
            dismissButton = { TextButton({ review = null }) { Text("Cancel") } })
    }
    Text(if (reconnect) "Use the original server address and email. Your offline changes stay in this kitchen. Disconnect to use another account."
        else "Open a separate offline copy of your self-hosted kitchen. Your local kitchen stays on this phone.")
    Text("Use Sync now to share offline edits with your server kitchen.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), enabled = ready,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), singleLine = true,
        label = { Text("Server address") }, placeholder = { Text("https://kitchen.example.com") })
    Text("HTTPS is the default. For a local HTTP server, include http:// and the port.",
        style = MaterialTheme.typography.bodySmall)
    OutlinedTextField(email, { email = it }, Modifier.fillMaxWidth(), enabled = ready,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), singleLine = true, label = { Text("Email") })
    if (create) OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), enabled = ready,
        singleLine = true, label = { Text("Name") })
    OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), enabled = ready,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), singleLine = true,
        visualTransformation = PasswordVisualTransformation(), label = { Text("Password") })
    if (create) Text("Use 8–128 characters for your password.", style = MaterialTheme.typography.bodySmall)
    Button({
        focus.clearFocus()
        val base = serverAddress(address)
        if (base != null && !base.isHttps) review = base.toString() else connect(null)
    }, Modifier.fillMaxWidth(), enabled = ready && address.isNotBlank() && email.isNotBlank() && password.isNotEmpty()) {
        Text(if (create) "Create server account" else "Sign in to server")
    }
    if (!reconnect) TextButton({ create = !create; password = "" }, enabled = ready) {
        Text(if (create) "Use an existing account" else "Create an account")
    }
}

@Composable
internal fun ServerImportDialog(review: ServerImportReview, ready: Boolean, send: (ServerCommand) -> Unit) {
    val empty = review.entries.isEmpty()
    fun cancel() { if (ready) send(ServerCommand.CancelImport) }
    AlertDialog(onDismissRequest = ::cancel,
        title = { Text(if (empty) "Nothing to import" else "Import to ${review.home}?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!empty) {
                    Text("${review.added} new · ${review.matched} matched · ${review.images} ${if (review.images == 1) "photo" else "photos"}",
                        style = MaterialTheme.typography.titleSmall)
                    Text("Other members will see the copies. Your local kitchen stays on this phone. Future edits stay separate.")
                    if (review.matched > 0)
                        Text("Matches keep the server version. A local recipe photo can fill a missing photo.")
                    Text("Device-only details such as product facts and timers stay here.")
                }
                if (review.remaining > 0) Text("Review the next batch after this one. ${review.remaining} more to review.")
                if (review.skipped > 0) Text("${review.skipped} already imported or matched here.")
                if (review.missingRecipes > 0) Text("${review.missingRecipes} skipped because the recipe is missing.")
                if (review.sharedLabels > 0) Text("Nutrition labels skipped to protect existing pantry data (${review.sharedLabels}).")
                for ((kind, entries) in review.entries.groupBy { it.kind }) {
                    val section = when (kind) {
                        CloudType.PantryItem -> "Pantry"
                        CloudType.ShoppingItem -> "Shopping"
                        CloudType.Recipe -> "Recipes"
                        CloudType.PlannedMeal -> "Planned meals"
                        CloudType.PantryOutcome -> "Used or wasted"
                    }
                    Text("$section (${entries.size})", style = MaterialTheme.typography.titleSmall)
                    for (row in entries) {
                        val action = when {
                            row.remoteId == null -> "Add"
                            row.photo != null -> "Add photo"
                            else -> "Keep server version"
                        }
                        Text("$action · ${row.title}")
                    }
                }
            }
        },
        confirmButton = {
            if (empty) TextButton(::cancel, enabled = ready) { Text("Done") }
            else TextButton({ send(ServerCommand.ConfirmImport(review)) }, enabled = ready) {
                Text(if (review.added + review.images > 0) "Import now" else "Confirm matches")
            }
        },
        dismissButton = { if (!empty) TextButton(::cancel, enabled = ready) { Text("Cancel") } })
}
