package com.georgevina.souschef

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException

@Composable
internal fun rememberServerCommunity(kitchen: Kitchen, selected: String): ServerCommunity? {
    val status by kitchen.serverStatus
    return remember(selected, status.host, status.email, status.selected, status.damaged) {
        kitchen.serverCommunity(selected)
    }
}

@Composable
internal fun ServerCommunityScreen(state: KitchenState, kitchen: Kitchen, server: ServerCommunity,
                                   direct: () -> Unit, open: (String) -> Unit) {
    val config = kitchen.communityConfig
    var accepted by remember(server.origin) { mutableStateOf(config.accepted(server.origin)) }
    if (!accepted) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionTitle(server.home.name)
            Text(server.host)
            Guidelines(server = true) { config.accept(server.origin); accepted = true }
            TextButton(direct) { Text("Use direct Community instead") }
        }
        return
    }
    var account by remember(server) { mutableStateOf<ServerCommunityAccount?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(server, retry) {
        error = null
        account = null
        try {
            val result = server.account()
            if (result.configured && !result.legacy) config.serverFilters(server.origin, server.hidden())
            account = result
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = "Couldn’t reach Community through this server. Check your connection or update the server." }
    }
    val status = account
    if (status?.configured != true) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionTitle(server.home.name)
            if (status == null && error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else {
                Text(error ?: "Community isn’t configured on this kitchen server.")
                Text("Saved recipes are available offline in Recipes.")
                Button({ retry++ }) { Text("Retry") }
            }
            TextButton(direct) { Text("Use direct Community instead") }
        }
        return
    }
    val cache = LocalContext.current.cacheDir
    val profile = status.profile
    val client = remember(server, profile?.id, status.legacy) { server.client(cache, profile, status.legacy) }
    var editing by rememberSaveable { mutableStateOf(false) }
    val publishing = kitchen.serverPublishing
    val share by publishing.state.collectAsState()
    val owner = profile?.let { Publisher(server.origin, it.id) }
    val result = share.takeIf { it.key == server.key && it.owner == owner }
    var shared by rememberSaveable(server.origin, profile?.id) { mutableStateOf(false) }
    Column {
        if (shared && owner != null) {
            SharedRecipesList(owner, share.busy, result?.message, result?.result,
                { server.mine(owner.cook, it) },
                { operation, id -> publishing.remove(server, operation, owner, id) }, { shared = false })
        }
        TextButton({ editing = true }) {
            Text("${server.home.name} · ${profile?.name ?: if (status.legacy) "Search and save" else if (status.connected) "Check account" else "Guest"}")
        }
        if (editing) {
            val action = rememberAction()
            ShareDialog("Server Community", action.busy, { editing = false }) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(server.host)
                    if (status.legacy) {
                        Text("This server supports search and saving private copies. Update it for likes, profiles and recipe updates. Hidden recipes and blocked cooks stay on this device.")
                    } else if (profile == null) {
                        Text(if (status.connected) "Couldn’t verify your profile. Reconnect Community on your server’s website."
                            else "Browse as a guest or connect a Community account on your server’s website to follow cooks, like and rate recipes.")
                    } else {
                        var name by rememberSaveable(profile) { mutableStateOf(profile.name) }
                        var bio by rememberSaveable(profile) { mutableStateOf(profile.bio) }
                        OutlinedTextField(name, { if (it.length <= 40) name = it }, Modifier.fillMaxWidth(),
                            label = { Text("Display name") }, singleLine = true)
                        OutlinedTextField(bio, { if (it.length <= 160) bio = it }, Modifier.fillMaxWidth(),
                            label = { Text("Bio") })
                        Text("Your name and bio are public.")
                        Button({ action.run {
                            account = status.copy(profile = server.edit(profile.id, name, bio))
                            editing = false
                        } }, enabled = !action.busy && name.isNotBlank() &&
                            (profile.name != name.trim() || profile.bio != bio.trim())) { Text("Save profile") }
                        OutlinedButton({ editing = false; shared = true }, enabled = !action.busy) { Text("My shared recipes") }
                        action.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                    OutlinedButton({ editing = false; retry++ }, enabled = !action.busy) { Text("Refresh account") }
                    TextButton(direct, enabled = !action.busy) { Text("Use direct Community instead") }
                }
            }
        }
        key(server.key.database, profile?.id, status.legacy) { CommunityBrowser(state, kitchen, client, config, result?.result, open) }
    }
}
