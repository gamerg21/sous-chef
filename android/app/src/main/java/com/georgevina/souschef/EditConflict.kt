package com.georgevina.souschef

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.unit.dp

internal data class EditConflict(val label: String, val household: String, val mine: String)

internal class FieldReview(private val keepMine: Boolean = true) {
    val conflicts = mutableListOf<EditConflict>()

    fun <T> choose(label: String, base: T, current: T, proposed: T,
                   display: (T) -> String = { it?.toString()?.ifBlank { null } ?: "None" }): T {
        if (proposed == base) return current
        if (current != base && current != proposed) {
            conflicts += EditConflict(label, display(current), display(proposed))
            if (!keepMine) return current
        }
        return proposed
    }
}

// Let the choices scroll with the comparison. Three stacked actions plus a
// fixed title can otherwise leave no room for the values in a short window.
@Composable
internal fun EditConflictDialog(conflicts: List<EditConflict>, busy: Boolean,
                                   back: () -> Unit, resolve: (Boolean) -> Unit) {
    val density = LocalDensity.current
    Dialog(onDismissRequest = back) {
        CompositionLocalProvider(LocalDensity provides density) {
            Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Review changes", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                    if (conflicts.isEmpty()) Text("The item changed again. Review your draft before saving.")
                    else {
                        Text("Choose which edits to keep. All other changes will be saved.")
                        conflicts.forEach {
                            HorizontalDivider()
                            Text("${it.label}\nHousehold · ${it.household}\nYours · ${it.mine}")
                        }
                        Button({ resolve(true) }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Use my changes") }
                        OutlinedButton({ resolve(false) }, Modifier.fillMaxWidth(), enabled = !busy) {
                            Text("Use household changes")
                        }
                    }
                    TextButton(back, Modifier.fillMaxWidth()) { Text("Keep editing") }
                }
            }
        }
    }
}
