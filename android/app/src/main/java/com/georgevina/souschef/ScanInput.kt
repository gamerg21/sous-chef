package com.georgevina.souschef

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.*

@Composable
internal fun ScanInput(storage: ScanPages, pages: List<String>, busy: Boolean, update: (List<String>) -> Unit,
                       loading: (Boolean) -> Unit, report: (String?) -> Unit, product: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var capture by rememberSaveable { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    val failed = "Couldn’t open that page. Choose another photo or try again."
    fun add(file: File? = null, read: (put: (ByteArray) -> Unit) -> Unit) {
        report(null)
        loading(true)
        scope.launch {
            val added = mutableListOf<String>()
            try {
                withContext(Dispatchers.IO) {
                    read { bytes ->
                        ensureActive()
                        require(added.size + pages.size < 6)
                        added.add(storage.add(bytes))
                    }
                }
                update(pages + added)
            } catch (e: CancellationException) {
                storage.clear(added)
                throw e
            } catch (_: Exception) {
                storage.clear(added)
                report(failed)
            } finally {
                file?.delete()
                loading(false)
            }
        }
    }
    val picker = rememberLauncherForActivityResult(PickMultipleVisualMedia(6)) { uris ->
        if (uris.size + pages.size > 6) report("Choose up to ${6 - pages.size} more pages.")
        else if (uris.isNotEmpty()) add { put ->
            for (uri in uris) {
                require(uri.scheme == "content")
                requireNotNull(context.contentResolver.openInputStream(uri)).use { put(PhotoCodec.fromStream(it, context.cacheDir)) }
            }
        }
    }
    val camera = rememberLauncherForActivityResult(TakePicture()) { success ->
        val file = capture?.let(::File)
        capture = null
        if (success && file != null) add(file) { put ->
            file.inputStream().use { put(PhotoCodec.fromStream(it, context.cacheDir)) }
        } else file?.delete()
    }
    var denied by remember { mutableStateOf(false) }
    val takePhoto = rememberCameraAction({ denied = true }) {
        denied = false
        try {
            val folder = File(context.cacheDir, "camera").apply { mkdirs() }
            val file = File.createTempFile("scan-", ".jpg", folder)
            capture = file.path
            camera.launch(FileProvider.getUriForFile(context, context.packageName + ".camera", file))
        } catch (_: Exception) {
            capture?.let { File(it).delete() }
            capture = null
            report(failed)
        }
    }
    if (denied) Text(CAMERA_DENIED, color = MaterialTheme.colorScheme.error)
    Text(if (product) "Add up to six clear photos, starting with the front of the package. English text is read on this device."
        else "Add up to six cookbook pages or screenshots in reading order. English text is read on this device.")
    Box {
        OutlinedButton({ menu = true }, enabled = !busy && pages.size < 6) {
            Icon(Icons.Default.Add, null)
            Text(if (product) "Add label photo" else "Add page")
        }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Text("Choose photos") }, {
                menu = false
                runCatching { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
                    .onFailure { report(failed) }
            })
            DropdownMenuItem({ Text("Take photo") }, {
                menu = false
                takePhoto()
            })
            SampleScan(pages.size, product) { render ->
                menu = false
                add { put -> put(render()) }
            }
        }
    }
    pages.forEachIndexed { index, key ->
        key(key) {
            val bitmap by produceState<Bitmap?>(null) {
                value = withContext(Dispatchers.IO) { runCatching { storage.bitmap(key, 300) }.getOrNull() }
            }
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    bitmap?.let { Image(it.asImageBitmap(), null, Modifier.size(64.dp, 80.dp).clip(RoundedCornerShape(8.dp))) }
                    val label = "Page ${index + 1}"
                    Text(label, Modifier.weight(1f).padding(start = 10.dp))
                    fun move(offset: Int) = update(pages.toMutableList().apply { add(index + offset, removeAt(index)) })
                    if (index > 0) IconButton({ move(-1) }, enabled = !busy) {
                        Icon(Icons.Default.KeyboardArrowUp, "Move $label up")
                    }
                    if (index < pages.lastIndex) IconButton({ move(1) }, enabled = !busy) {
                        Icon(Icons.Default.KeyboardArrowDown, "Move $label down")
                    }
                    IconButton({ storage.clear(listOf(key)); update(pages - key) }, enabled = !busy) {
                        Icon(Icons.Default.Close, "Remove $label")
                    }
                }
            }
        }
    }
}
