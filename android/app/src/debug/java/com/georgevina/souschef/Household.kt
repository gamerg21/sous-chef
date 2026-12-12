package com.georgevina.souschef

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.core.net.toUri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun Household(kitchen: Kitchen, state: KitchenState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val probe = remember { ProbeServer { name -> context.assets.open(name).use { it.readBytes() } } }
    var error by remember { mutableStateOf<String?>(null) }
    var opening by remember { mutableStateOf(false) }
    DisposableEffect(probe) { onDispose { probe.close() } }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val local = state.selected == "local"
        if (local) InfoPanel("Local kitchen", "Your food, recipes and meals stay on this phone. A shared kitchen opens separately.")
        else InfoPanel("Development household", "This is the isolated test kitchen. Pending changes on this phone · " + state.pending)
        state.syncStatus?.let { Text(it) }
        Text("Native sync", style = MaterialTheme.typography.titleLarge)
        Text("Connect over USB to the test page on your Mac. Chrome signs in to Apple. Only the separate Android test kitchen can sync.")
        if (state.syncing) {
            Text("Waiting for the browser. Leave it open until the transfer finishes.")
            OutlinedButton({ kitchen.cancelSync() }) { Text("Cancel sync") }
        } else {
            Button(onClick = {
                scope.launch {
                    error = null
                    opening = true
                    val channel = try {
                        withContext(Dispatchers.IO) { BrowserExchange.start(kitchen.currentHousehold) }
                    } catch (_: IOException) {
                        error = "Couldn’t open the local transfer."
                        opening = false
                        return@launch
                    }
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, channel.url.toUri()).apply {
                            addCategory(Intent.CATEGORY_BROWSABLE)
                        })
                        kitchen.exchange(channel)
                    } catch (_: ActivityNotFoundException) {
                        channel.close()
                        error = "A web browser is required."
                    } finally { opening = false }
                }
            }, enabled = !opening && !state.busy && state.placement != null, modifier = Modifier.fillMaxWidth()) {
                Text(if (local) "Connect test household" else "Sync test household")
            }
            if (!local) OutlinedButton({ kitchen.useLocal() }, enabled = !state.busy) { Text("Switch to local kitchen") }
        }
        HorizontalDivider()
        Text("CloudKit test", style = MaterialTheme.typography.titleLarge)
        Text("Use a development invitation, a CloudKit web API token and a separate test Apple Account. Sign in only in Apple’s browser window.")
        Text("This opens a temporary test page in your browser. It can join a test kitchen, read shared food and photos, and add a test shopping item.")
        Button(enabled = !opening && !state.busy, modifier = Modifier.fillMaxWidth(), onClick = {
            scope.launch {
                error = null
                opening = true
                try {
                    val url = withContext(Dispatchers.IO) { probe.start() }
                    context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).apply {
                        addCategory(Intent.CATEGORY_BROWSABLE)
                    })
                } catch (_: IOException) {
                    error = "Couldn’t start the test page. Check that local port 8794 is free."
                } catch (_: ActivityNotFoundException) {
                    probe.close()
                    error = "A web browser is required for this test."
                } finally {
                    opening = false
                }
            }
        }) { Text("Open CloudKit test") }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}
