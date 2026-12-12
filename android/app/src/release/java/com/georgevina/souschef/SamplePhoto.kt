package com.georgevina.souschef

import androidx.compose.runtime.Composable

@Composable
internal fun SamplePhoto(@Suppress("UNUSED_PARAMETER") importPhoto: (() -> ByteArray) -> Unit) {}

@Suppress("UNUSED_PARAMETER")
@Composable
internal fun SampleScan(index: Int, add: (() -> ByteArray) -> Unit) {}
