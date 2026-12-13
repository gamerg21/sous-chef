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
internal fun ServerSettings(state: KitchenState, server: ServerStatus, send: (ServerCommand) -> Unit) {
    if (state.selected.startsWith("household-")) {
        Text("Return to your local kitchen before connecting a companion server. Your iCloud household stays separate.")
        return
    }
    var sync by remember(server.selected?.id) { mutableStateOf(false) }
    var disconnect by remember { mutableStateOf(false) }
    var enable by remember(server.selected?.id) { mutableStateOf(false) }
    val ready = server.loaded && !state.busy && !server.syncing
    Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!ready) LinearProgressIndicator(Modifier.fillMaxWidth())
        server.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        if (server.host != null) {
            SectionTitle(server.selected?.name ?: "Server kitchen")
            Text(server.host)
            Text(listOfNotNull(server.email, server.selected?.role).joinToString(" · "))
            server.refreshed?.let {
                Text("Last download " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)))
            }
            Text("${state.items.count { !it.shopping }} pantry items · ${state.recipes.size} recipes · " +
                "${state.items.count { it.shopping && !it.checked }} to buy · ${state.meals.size} planned meals")
            server.selected?.let { home ->
                Row(Modifier.fillMaxWidth().toggleable(server.automatic, enabled = ready, role = Role.Switch) { on ->
                    if (on) enable = true else send(ServerCommand.Automatic(home.id, false))
                }, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Sync automatically", Modifier.weight(1f))
                    Switch(server.automatic, onCheckedChange = null, enabled = ready)
                }
                Text(when {
                    state.session?.showing == false -> "While cooking is paused, pull down to download changes. Sync now also sends your edits and deletions."
                    server.automatic -> "Syncs when you open this kitchen and after edits. Pull down to sync now."
                    else -> "Pull down or refresh to download changes. Sync now also sends your edits and deletions."
                }, style = MaterialTheme.typography.bodyMedium)
            }
            if (server.selected != null) Button({ sync = true }, Modifier.fillMaxWidth(), enabled = ready) { Text("Sync now") }
            OutlinedButton({ send(ServerCommand.Refresh) }, Modifier.fillMaxWidth(), enabled = ready) { Text("Refresh from server") }
            if (server.selected != null) OutlinedButton({ send(ServerCommand.ReviewImport) },
                Modifier.fillMaxWidth(), enabled = ready) { Text("Import local kitchen") }
            if (server.homes.size > 1 || server.selected == null && server.homes.isNotEmpty()) {
                SectionTitle("Switch kitchen")
                Text("Each kitchen keeps its own offline copy on this phone.")
                for (home in server.homes) if (home.id != server.selected?.id) {
                    OutlinedButton({ send(ServerCommand.Open(home)) }, Modifier.fillMaxWidth(), enabled = ready) {
                        Text(home.name + " · " + home.role)
                    }
                }
            }
        } else if (server.loaded && !server.damaged) {
            ServerSignIn(ready, send)
        }
        if (server.host != null || server.damaged || state.selected.startsWith("server-")) {
            TextButton({ disconnect = true }, enabled = ready) { Text("Disconnect", color = MaterialTheme.colorScheme.error) }
        }
    }
    if (enable && server.selected != null) AlertDialog(onDismissRequest = { enable = false },
        title = { Text("Sync ${server.selected.name} automatically?") },
        text = { Text("Send existing offline changes and future edits, including photos and deletions, to this kitchen while the app is open. Other members will see them. Disconnecting turns this off.") },
        confirmButton = {
            TextButton({ enable = false; send(ServerCommand.Automatic(server.selected.id, true)) }, enabled = ready) {
                Text("Turn on sync")
            }
        }, dismissButton = { TextButton({ enable = false }) { Text("Cancel") } })
    if (sync && server.selected != null) AlertDialog(onDismissRequest = { sync = false },
        title = { Text("Sync with ${server.selected.name}?") },
        text = { Text("Send offline changes, including photos and deletions, to this shared kitchen and download the latest changes. Other members can see each batch as it arrives, even if a later batch fails.") },
        confirmButton = {
            TextButton({ sync = false; send(ServerCommand.Sync) }, enabled = ready) { Text("Send changes") }
        }, dismissButton = { TextButton({ sync = false }) { Text("Cancel") } })
    if (disconnect) AlertDialog(onDismissRequest = { disconnect = false },
        title = { Text("Disconnect server?") },
        text = { Text("Return to your local kitchen and forget this session. Sign in again to reopen your offline server copies. Nothing on the server will be deleted.") },
        confirmButton = {
            TextButton({ disconnect = false; send(ServerCommand.Disconnect) }, enabled = ready) { Text("Disconnect server") }
        }, dismissButton = { TextButton({ disconnect = false }) { Text("Cancel") } })
}

@Composable
private fun ServerSignIn(ready: Boolean, send: (ServerCommand) -> Unit) {
    var address by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var create by rememberSaveable { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current
    Text("Open a separate offline copy of your self-hosted kitchen. Your local kitchen stays on this phone.")
    Text("Use Sync now to share offline edits with your server kitchen.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), enabled = ready,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), singleLine = true,
        label = { Text("Server address") }, placeholder = { Text("https://kitchen.example.com") })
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
        send(ServerCommand.Connect(address, email, password, create, name))
        password = ""
    }, Modifier.fillMaxWidth(), enabled = ready && address.isNotBlank() && email.isNotBlank() && password.isNotEmpty()) {
        Text(if (create) "Create server account" else "Sign in to server")
    }
    TextButton({ create = !create; password = "" }, enabled = ready) {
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
