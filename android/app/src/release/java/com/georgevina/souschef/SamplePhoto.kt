package com.georgevina.souschef

import androidx.compose.runtime.Composable

@Composable
internal fun SamplePhoto(@Suppress("UNUSED_PARAMETER") importPhoto: (() -> ByteArray) -> Unit) {}

@Suppress("UNUSED_PARAMETER")
@Composable
internal fun SampleScan(index: Int, product: Boolean, add: (() -> ByteArray) -> Unit) {}

@Composable
@Suppress("UNUSED_PARAMETER")
internal fun SampleBarcode(add: (() -> ByteArray) -> Unit) {}

@Composable
@Suppress("UNUSED_PARAMETER")
internal fun SampleLiveBarcode(read: (String) -> Unit) {}
