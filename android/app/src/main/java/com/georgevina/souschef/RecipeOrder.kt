package com.georgevina.souschef

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

internal fun <T> List<T>.relocate(from: Int, to: Int) = toMutableList().apply {
    add(to, removeAt(from))
}

// Keep the rows stationary during a gesture. A cancelled drag never mutates the draft.
private class RecipeDrag(val count: Int) {
    val rows = arrayOfNulls<LayoutCoordinates>(count)
    var source by mutableIntStateOf(-1)
    var target by mutableIntStateOf(-1)
    var pointerY = 0f

    fun locate() {
        target = rows.indexOfFirst { row ->
            row != null && row.isAttached && pointerY < row.positionInRoot().y + row.size.height
        }.let { if (it < 0) count - 1 else it }
    }

    fun reset() {
        source = -1
        target = -1
    }
}

@Composable
internal fun <T> RecipeOrder(
    kind: String, rows: List<T>, scroll: ScrollState, viewport: () -> Rect,
    describe: (T) -> String, update: (List<T>) -> Unit
) {
    val drag = remember(rows) { RecipeDrag(rows.size) }
    val edge = with(LocalDensity.current) { 48.dp.toPx() }
    val move by rememberUpdatedState(update)
    LaunchedEffect(drag, drag.source) {
        if (drag.source < 0) return@LaunchedEffect
        while (drag.source >= 0) {
            withFrameNanos { }
            if (drag.source < 0) break
            drag.locate()
            val bounds = viewport()
            val delta = when {
                drag.pointerY < bounds.top + edge && drag.target > 0 -> -edge / 8
                drag.pointerY > bounds.bottom - edge && drag.target < rows.lastIndex -> edge / 8
                else -> 0f
            }
            if (delta != 0f) scroll.scrollBy(delta)
        }
    }

    Text("Drag a handle or use the arrows to move a $kind.", style = MaterialTheme.typography.bodySmall)
    rows.forEachIndexed { index, row ->
        val label = "$kind ${index + 1}"
        val colors = MaterialTheme.colorScheme
        val color = when (index) {
            drag.target -> colors.primaryContainer
            drag.source -> colors.secondaryContainer
            else -> colors.surfaceContainerLow
        }
        Surface(Modifier.fillMaxWidth().onGloballyPositioned { drag.rows[index] = it },
            shape = MaterialTheme.shapes.medium, color = color) {
            Column(Modifier.padding(8.dp)) {
                Text("${index + 1}. ${describe(row)}", maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    var handle by remember { mutableStateOf<LayoutCoordinates?>(null) }
                    Box(Modifier.size(48.dp).onGloballyPositioned { handle = it }.pointerInput(drag, index) {
                        detectDragGestures(
                            onDragStart = {
                                drag.source = index
                                drag.target = index
                                drag.pointerY = requireNotNull(handle).localToRoot(it).y
                            },
                            onDragCancel = drag::reset,
                            onDragEnd = {
                                if (drag.target != index && drag.target in rows.indices)
                                    move(rows.relocate(index, drag.target))
                                drag.reset()
                            }
                        ) { change, _ ->
                            change.consume()
                            drag.pointerY = requireNotNull(handle).localToRoot(change.position).y
                            drag.locate()
                        }
                    }, contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Menu, "Drag $label")
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton({ update(rows.relocate(index, index - 1)) }, enabled = index > 0) {
                        Icon(Icons.Default.KeyboardArrowUp, "Move $label up")
                    }
                    IconButton({ update(rows.relocate(index, index + 1)) }, enabled = index < rows.lastIndex) {
                        Icon(Icons.Default.KeyboardArrowDown, "Move $label down")
                    }
                }
            }
        }
    }
}
