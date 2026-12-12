package com.georgevina.souschef

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun SwipeActions(
    enabled: Boolean,
    remove: () -> Unit,
    leading: String? = null,
    onLeading: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val swipe = rememberSwipeToDismissBoxState()
    LaunchedEffect(swipe.currentValue) {
        val direction = swipe.currentValue
        if (direction != SwipeToDismissBoxValue.Settled) {
            // Undo restores the original row key. A canceled prompt or a use
            // action also keeps the row, so always return it to the center.
            swipe.snapTo(SwipeToDismissBoxValue.Settled)
            if (enabled) {
                if (direction == SwipeToDismissBoxValue.EndToStart) remove()
                else if (leading != null) onLeading()
            }
        }
    }
    SwipeToDismissBox(state = swipe, enableDismissFromStartToEnd = enabled && leading != null,
        enableDismissFromEndToStart = enabled, backgroundContent = {
            val colors = MaterialTheme.colorScheme
            val end = swipe.dismissDirection == SwipeToDismissBoxValue.EndToStart
            if (end || swipe.dismissDirection == SwipeToDismissBoxValue.StartToEnd) {
                Box(Modifier.fillMaxSize().background(if (end) colors.error else colors.primary, RoundedCornerShape(16.dp))
                    .padding(horizontal = 20.dp), contentAlignment = if (end) Alignment.CenterEnd else Alignment.CenterStart) {
                    if (end) Icon(Icons.Default.Delete, "Delete", tint = colors.onError)
                    else Text(leading.orEmpty(), color = colors.onPrimary, style = MaterialTheme.typography.labelLarge)
                }
            }
        }) { content() }
}
