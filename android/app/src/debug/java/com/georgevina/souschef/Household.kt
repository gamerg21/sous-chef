package com.georgevina.souschef

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.core.net.toUri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun Household() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val probe = remember { ProbeServer { name -> context.assets.open(name).use { it.readBytes() } } }
    var error by remember { mutableStateOf<String?>(null) }
    var opening by remember { mutableStateOf(false) }
    DisposableEffect(probe) { onDispose { probe.close() } }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        InfoPanel("Local kitchen", "Your pantry and shopping list are saved on this phone. They stay separate from the test household.")
        Text("CloudKit test", style = MaterialTheme.typography.titleLarge)
        Text("Use a development invitation, a CloudKit web API token and a separate test Apple Account. Sign in only in Apple’s browser window.")
        Text("This opens a temporary test page in your browser. It can join a test kitchen, read shared food and photos, and add a test shopping item.")
        Button(enabled = !opening, modifier = Modifier.fillMaxWidth(), onClick = {
            scope.launch {
                error = null
                opening = true
                try {
                    val url = withContext(Dispatchers.IO) { probe.start() }
                    context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).apply {
                        addCategory(Intent.CATEGORY_BROWSABLE)
                    })
                } catch (_: IOException) {
                    error = "Couldn’t start the test page. Check that local port 8794 is free."
                } catch (_: ActivityNotFoundException) {
                    probe.close()
                    error = "A web browser is required for this test."
                } finally {
                    opening = false
                }
            }
        }) { Text("Open CloudKit test") }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}
