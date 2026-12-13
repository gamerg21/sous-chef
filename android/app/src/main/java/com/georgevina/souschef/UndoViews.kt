package com.georgevina.souschef

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay

internal class UndoPreferences(context: Context) {
    private val preferences = context.getSharedPreferences("undo", Context.MODE_PRIVATE)
    var button by mutableStateOf(preferences.getBoolean("showsBar", false))
        private set
    var shake by mutableStateOf(preferences.getBoolean("shake", false))
        private set
    var bar by mutableStateOf<DeleteNotice?>(null)
        private set
    var confirmation by mutableStateOf<DeleteNotice?>(null)
        private set
    var started = 0L
        private set

    fun showButton(value: Boolean) {
        button = value
        if (!value) bar = null
        preferences.edit { putBoolean("showsBar", value) }
    }

    fun listen(value: Boolean) {
        shake = value
        if (!value) confirmation = null
        preferences.edit { putBoolean("shake", value) }
    }

    fun announce(notice: DeleteNotice) {
        confirmation = null
        started = SystemClock.elapsedRealtime()
        bar = notice.takeIf { button }
    }

    fun offer(notice: DeleteNotice) {
        if (!shake) return
        bar = null
        confirmation = notice
    }

    fun dismiss() {
        bar = null
        confirmation = null
    }
}

@Composable
internal fun UndoSettings(undo: UndoPreferences) {
    val context = LocalContext.current
    val available = remember(context) {
        context.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null
    }
    SectionTitle("Undo deletions")
    @Composable fun option(label: String, checked: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
        Row(Modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = change),
            verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f))
            Switch(checked, null, enabled = enabled)
        }
    }
    option("Shake to undo", undo.shake, available, undo::listen)
    option("Undo button after deleting", undo.button, change = undo::showButton)
    Text(if (available) "Shake to review your last deletion before restoring it. The Undo button stays visible for five seconds."
         else "This device has no accelerometer. You can show Undo for five seconds after deleting.",
        style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun UndoEvents(kitchen: Kitchen, state: KitchenState) {
    val undo = kitchen.undo
    val notice = state.deletion ?: return
    if (undo.bar == notice) {
        val timeout = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
            5000L, containsText = true, containsControls = true) ?: 5000L
        LaunchedEffect(notice.token, timeout) {
            delay(timeout - (SystemClock.elapsedRealtime() - undo.started))
            if (undo.bar == notice) undo.dismiss()
        }
    }
    if (!undo.shake || state.busy || state.error) return
    if (undo.confirmation == notice) {
        AlertDialog(onDismissRequest = undo::dismiss,
            title = { Text("Bring back ${notice.name}?") },
            text = { Text(if (state.offline || !state.selected.startsWith("household-")) "It comes back as it was."
                else "Your household will see it again after sync.") },
            confirmButton = { TextButton({ kitchen.undoDelete(notice) }) { Text("Undo delete") } },
            dismissButton = { TextButton(undo::dismiss) { Text("Cancel") } })
        return
    }
    val context = LocalContext.current
    LifecycleResumeEffect(notice.token) {
        val sensors = context.getSystemService(SensorManager::class.java)
        val sensor = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val recognizer = ShakeRecognizer()
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(event: SensorEvent) {
                val g = SensorManager.GRAVITY_EARTH.toDouble()
                if (recognizer.add(event.values[0] / g, event.values[1] / g, event.values[2] / g, event.timestamp * 1e-9)
                    && kitchen.state.value.deletion == notice) undo.offer(notice)
            }
        }
        if (sensor != null) sensors.registerListener(listener, sensor, 16_667)
        onPauseOrDispose { sensors?.unregisterListener(listener) }
    }
}

@Composable
internal fun UndoBar(kitchen: Kitchen, state: KitchenState) {
    val notice = kitchen.undo.bar ?: return
    if (notice != state.deletion) return
    Snackbar(Modifier.padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.extraLarge,
        action = {
            TextButton({ kitchen.undoDelete(notice) }, enabled = !state.busy) {
                Text("Undo", color = MaterialTheme.colorScheme.inversePrimary)
            }
        },
        dismissAction = {
            IconButton(kitchen.undo::dismiss) { Icon(Icons.Default.Close, "Dismiss undo") }
        }) { Text("Deleted ${notice.name}", maxLines = 1, overflow = TextOverflow.Ellipsis) }
}
