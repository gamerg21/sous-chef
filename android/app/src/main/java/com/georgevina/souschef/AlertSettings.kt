package com.georgevina.souschef

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect

@Composable
internal fun rememberAlertAccess(): MutableState<AlertAccess> {
    val context = LocalContext.current
    val current = remember(context) { mutableStateOf(context.alertAccess()) }
    LifecycleResumeEffect(context) {
        current.value = context.alertAccess()
        onPauseOrDispose {}
    }
    return current
}

internal class AlertControls(
    val access: AlertAccess,
    val canRequest: Boolean,
    val unavailable: Boolean,
    val open: (AlertDestination) -> Unit,
    val request: () -> Unit,
)

// Both Cook and Settings must be able to recover without opting into the
// daily reminder. Only the reminder switch or welcome tour may turn it on.
@Composable
internal fun rememberAlertControls(kitchen: Kitchen): AlertControls {
    val context = LocalContext.current
    var access by rememberAlertAccess()
    var requested by rememberSaveable { mutableStateOf(false) }
    var unavailable by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        access = context.alertAccess()
        kitchen.refreshTimers()
    }
    val canRequest = access.needsPermission && !requested
    fun open(destination: AlertDestination) {
        unavailable = !access.destination(destination).open(context)
    }
    return AlertControls(access, canRequest, unavailable, ::open) {
        if (Build.VERSION.SDK_INT >= 33 && canRequest) {
            requested = true
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else open(AlertDestination.App)
    }
}

@Composable
private fun PermissionRow(label: String, value: String, warning: Boolean, action: (() -> Unit)?) {
    val tap = if (action == null) Modifier.semantics(mergeDescendants = true) {} else Modifier.clickable(role = Role.Button, onClick = action)
    Row(tap.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        TrailingDetailRow(Modifier.weight(1f), leading = {
            Text(label, fontWeight = FontWeight.Medium)
        }, trailing = {
            Text(value, color = when {
                warning -> MaterialTheme.colorScheme.error
                value == "On" || value == "Allowed" -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            })
        })
        if (action != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null,
            Modifier.padding(start = 6.dp).size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun AlertPermissions(controls: AlertControls, remind: Boolean) {
    val access = controls.access
    SectionTitle("Permissions")
    Surface(shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Column {
            PermissionRow("App notifications", if (access.notifications) "On" else "Off", !access.notifications) {
                controls.open(AlertDestination.App)
            }
            @Composable
            fun channel(label: String, state: ChannelState, destination: AlertDestination, needed: Boolean = true) {
                HorizontalDivider()
                val value = when {
                    !access.notifications -> "Blocked"
                    state == ChannelState.Off -> "Off"
                    state == ChannelState.Silent -> "Silent"
                    state == ChannelState.Default -> "Allowed"
                    else -> "On"
                }
                PermissionRow(label, value, needed && access.notifications &&
                    (state == ChannelState.Off || state == ChannelState.Silent),
                    if (!access.notifications || state == ChannelState.Default) null else { { controls.open(destination) } })
            }
            channel("Finished timers", access.finished, AlertDestination.Finish)
            channel("Live countdowns", access.countdown, AlertDestination.Countdown)
            channel("Expiry notifications", access.expiry, AlertDestination.Expiry, remind)
            if (Build.VERSION.SDK_INT >= 31) {
                HorizontalDivider()
                PermissionRow("Exact alarms", if (access.exact) "On" else "Off", !access.exact) {
                    controls.open(AlertDestination.Exact)
                }
            }
        }
    }
    if (controls.canRequest) Button(controls.request, Modifier.fillMaxWidth()) { Text("Allow notifications") }
    val explanation = when {
        !access.notifications -> "Keep Sous Chef open for timer alerts. Allow notifications to see countdowns and get alerts outside the app."
        !access.canFinish -> "Keep Sous Chef open for timer alerts. Tap Finished timers to enable alerts outside the app."
        access.finished == ChannelState.Silent -> "Finished timers are silent. Tap Finished timers to check the sound in Android."
        !access.exact -> "Timer alerts may arrive late. Tap Exact alarms to allow precise timing."
        !access.canCountDown -> "Tap Live countdowns to see running timers outside Sous Chef."
        else -> "Android controls sound and lock screen visibility. Choose a notification category to change its settings after first use."
    }
    Text(explanation, style = MaterialTheme.typography.bodyMedium)
    if (controls.unavailable) Text("Open Sous Chef in Android Settings to review alert access.",
        color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun AlertOptions(kitchen: Kitchen) {
    val controls = rememberAlertControls(kitchen)
    val access = controls.access
    val (message, label, destination) = when {
        !access.notifications -> Triple("Keep Sous Chef open for timer alerts.", "Enable alerts", AlertDestination.App)
        !access.canFinish -> Triple("Keep Sous Chef open for timer alerts.", "Timer alerts", AlertDestination.Finish)
        access.finished == ChannelState.Silent -> Triple("Finished timers are silent.", "Timer sound", AlertDestination.Finish)
        !access.exact -> Triple("Background alerts may be late without exact alarms.", "Exact alarms", AlertDestination.Exact)
        !access.canCountDown -> Triple("Live countdowns are off.", "Countdowns", AlertDestination.Countdown)
        else -> return
    }
    if (controls.unavailable) {
        Text("Check timer permissions in Android settings.", style = MaterialTheme.typography.bodySmall)
        return
    }
    TrailingDetailRow(leading = { Text(message, style = MaterialTheme.typography.bodySmall) }, trailing = {
        TextButton({ if (controls.canRequest) controls.request() else controls.open(destination) }) { Text(label) }
    })
}
