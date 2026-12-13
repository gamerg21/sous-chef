package com.georgevina.souschef

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun PantrySwipe(
    swipes: RowSwipes, key: String, food: Food, step: String, enabled: Boolean,
    use: () -> Unit, add: () -> Unit, toList: () -> Unit, remove: () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val ink = if (isSystemInDarkTheme()) Color.Black else Color.White
    val take = SwipeAction("Use", "Use $step ${food.unit} of ${food.name}", insightOrange(), ink, use) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(15.dp, 2.dp).background(LocalContentColor.current))
        }
    }
    val refill = SwipeAction("Add", "Add $step ${food.unit} to ${food.name}", colors.primary, colors.onPrimary, add) {
        Icon(Icons.Default.Add, null)
    }
    val shop = shoppingAction("To list", "Add ${food.name} to shopping list", toList)
    SwipeActions(swipes, key, food.name, enabled,
        trailing = listOf(removeAction(food.name, remove), shop),
        leading = if (food.out) listOf(refill) else listOf(take, refill),
        summaryContent = { showIcon ->
            if (showIcon) Icon(painterResource(food.pantrySymbol()), null, tint = colors.primary)
            Column {
                Text(food.name, style = MaterialTheme.typography.titleSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (food.out) "Out" else food.amount, color = colors.primary,
                    style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }, content = content)
}
