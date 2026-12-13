package com.georgevina.souschef

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.TakePicture
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val LocalPhotos = staticCompositionLocalOf<Photos?> { null }

@Composable
internal fun KitchenPhoto(digest: String?, pixels: Int, modifier: Modifier, description: String? = null, rounded: Boolean = true) {
    val photos = LocalPhotos.current ?: return
    if (digest == null) return
    key(photos, digest, pixels) {
        val image by produceState<Bitmap?>(null) {
            value = withContext(Dispatchers.IO) {
                runCatching { photos.read(digest)?.let { PhotoCodec.decode(it, pixels) } }.getOrNull()
            }
        }
        val shape = if (rounded) modifier.clip(RoundedCornerShape(14.dp)) else modifier
        val bitmap = image
        if (bitmap == null) Surface(shape, color = MaterialTheme.colorScheme.surfaceVariant) {}
        else Image(bitmap.asImageBitmap(), description, shape, contentScale = ContentScale.Crop)
    }
}

@Composable
internal fun PhotoEditor(digest: String?, busy: Boolean, setBusy: (Boolean) -> Unit, update: (String?) -> Unit) {
    val photos = LocalPhotos.current ?: return
    KitchenPhoto(digest, 900, Modifier.fillMaxWidth().height(180.dp), "Selected photo")
    PhotoInput(if (digest == null) "Add photo" else "Change photo", busy, setBusy,
        { photos.stage(it) }, { update(it) }, trailing = {
            if (digest != null) TextButton({ update(null) }, enabled = !busy) { Text("Remove photo") }
        })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PhotoInput(label: String, busy: Boolean, setBusy: (Boolean) -> Unit,
                        process: (ByteArray) -> String, result: (String) -> Unit,
                        barcode: Boolean = false, live: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var capture by rememberSaveable { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf(false) }
    fun load(file: File? = null, data: () -> ByteArray) {
        error = false
        setBusy(true)
        scope.launch {
            try {
                result(withContext(Dispatchers.IO) { process(data()) })
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = true
            } finally {
                file?.delete()
                setBusy(false)
            }
        }
    }
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri: Uri? ->
        if (uri != null) load {
            require(uri.scheme == "content")
            requireNotNull(context.contentResolver.openInputStream(uri)).use { PhotoCodec.fromStream(it, context.cacheDir) }
        }
    }
    val camera = rememberLauncherForActivityResult(TakePicture()) { saved ->
        val file = capture?.let(::File)
        capture = null
        if (saved && file != null) load(file) {
            file.inputStream().use { PhotoCodec.fromStream(it, context.cacheDir) }
        } else file?.delete()
    }
    var denied by remember { mutableStateOf(false) }
    val takePhoto = rememberCameraAction({ denied = true }) {
        denied = false
        try {
            val folder = File(context.cacheDir, "camera").apply { mkdirs() }
            val file = File.createTempFile("capture-", ".jpg", folder)
            capture = file.path
            camera.launch(FileProvider.getUriForFile(context, context.packageName + ".camera", file))
        } catch (_: Exception) {
            capture?.let { File(it).delete() }
            capture = null
            error = true
        }
    }
    if (denied) Text(CAMERA_DENIED, color = MaterialTheme.colorScheme.error)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box {
            OutlinedButton({ menu = true }, enabled = !busy) {
                Text(label)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (live != null) DropdownMenuItem({ Text("Live camera") }, onClick = {
                    menu = false
                    live()
                })
                DropdownMenuItem({ Text("Choose photo") }, onClick = {
                    menu = false
                    runCatching { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
                        .onFailure { error = true }
                })
                DropdownMenuItem({ Text("Take photo") }, onClick = {
                    menu = false
                    takePhoto()
                })
                if (barcode) SampleBarcode { data ->
                    menu = false
                    load(data = data)
                } else SamplePhoto { data ->
                    menu = false
                    load(data = data)
                }
            }
        }
        trailing()
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (error) Text(if (barcode) "Couldn’t read a product barcode. Try a clearer photo or type the digits."
        else "Couldn’t read this photo. Try another image.", color = MaterialTheme.colorScheme.error)
}
