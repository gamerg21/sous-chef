package com.georgevina.souschef

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

internal val KitchenState.kitchenLabel get() = when {
    selected == "local" -> "On this device"
    BuildConfig.DEBUG -> "Test kitchen"
    else -> "iCloud household"
}

@Composable
internal fun CloudHousehold(kitchen: Kitchen, state: KitchenState) {
    val context = LocalContext.current
    val current = kitchen.currentHousehold
    val development = CloudSite.current == CloudSite.Development
    val ready = !state.busy && state.placement != null && !state.error
    if (current == null) {
        InfoPanel("Local kitchen", if (BuildConfig.CLOUD_TAB)
            "This kitchen stays on your phone. Connecting opens a separate copy of your iCloud kitchen. Your local items won’t be uploaded."
            else "Your kitchen is stored on this phone and works offline.")
    } else {
        InfoPanel(if (development) "Development household" else "iCloud household",
            (if (current.shared) "Member" else "Owner") + " · " + state.pending + " pending changes")
        Text("You can work offline. Sync to send changes and check for updates from your household.")
    }
    state.syncStatus?.let { Text(it) }
    if (state.syncing) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text("Keep the browser open until the transfer finishes.")
        OutlinedButton({ kitchen.cancelSync() }) { Text("Cancel sync") }
        return
    }
    if (BuildConfig.CLOUD_TAB && (current == null || CloudSite.current.accepts(current))) {
        Text(if (development) "iCloud on this phone · Development" else "Connect through Chrome",
            style = MaterialTheme.typography.titleMedium)
        Text(if (development) "Only the isolated Android test kitchen can open here. The development website must verify this build first."
             else "Sign in with Apple in Chrome to open an existing kitchen or accept a private invitation. Your Apple sign-in stays in the browser.")
        Button({
            kitchen.exchange(CloudTab(context, current).start())
        }, enabled = ready, modifier = Modifier.fillMaxWidth()) {
            Text(if (current == null) "Connect with iCloud" else "Sync with iCloud")
        }
    } else Text("iCloud connection is unavailable in this build.")
    if (current != null) {
        OutlinedButton({ kitchen.useLocal() }, enabled = ready) { Text("Switch to local kitchen") }
        Text("Switching keeps pending changes on this phone. Reconnect with the same account and household to sync them.",
            style = MaterialTheme.typography.bodySmall)
    }
}
