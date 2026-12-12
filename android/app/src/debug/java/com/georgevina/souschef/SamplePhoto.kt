package com.georgevina.souschef

import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap

// Allows device testing without granting access to a tester's personal media.
@Composable
internal fun SamplePhoto(importPhoto: (() -> ByteArray) -> Unit) {
    val context = LocalContext.current
    DropdownMenuItem({ Text("Use test image") }, onClick = {
        importPhoto { PhotoCodec.encode(requireNotNull(context.getDrawable(R.drawable.sous_chef)).toBitmap(800, 800)) }
    })
}
