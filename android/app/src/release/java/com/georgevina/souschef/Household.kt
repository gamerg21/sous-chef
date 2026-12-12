package com.georgevina.souschef

import androidx.compose.runtime.Composable

@Composable
internal fun Household(kitchen: Kitchen, state: KitchenState) {
    InfoPanel("Local kitchen", "This kitchen is saved on this device. Household sharing is still in development.")
}
