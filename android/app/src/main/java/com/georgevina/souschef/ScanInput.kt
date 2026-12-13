package com.georgevina.souschef

import android.content.Intent
import android.graphics.Bitmap
import android.provider.MediaStore
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.*

internal const val MAX_COOKBOOK_PAGES = 6
internal const val MAX_LABEL_PHOTOS = 4

internal fun scanPhotoRequest(remaining: Int): PickVisualMediaRequest {
    require(remaining in 1..MAX_COOKBOOK_PAGES)
    return PickVisualMediaRequest.Builder().setMediaType(PickVisualMedia.ImageOnly).apply {
        if (remaining > 1) setMaxItems(remaining).setOrderedSelection(true)
    }.build()
}

@Composable
internal fun ScanInput(storage: ScanPages, pages: List<String>, busy: Boolean, update: (List<String>) -> Unit,
                       loading: (Boolean) -> Unit, report: (String?) -> Unit, product: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var capture by rememberSaveable { mutableStateOf<String?>(null) }
    // Previously saved label drafts may already have five or six images.
    // Keep them readable and removable, but do not offer another slot.
    val limit = if (product) MAX_LABEL_PHOTOS else MAX_COOKBOOK_PAGES
    val remaining = (limit - pages.size).coerceAtLeast(0)
    val failed = "Couldn’t open that page. Choose another photo or try again."
    fun add(file: File? = null, expected: Int = 1, read: (put: (ByteArray) -> Unit) -> Unit) {
        report(null)
        loading(true)
        scope.launch {
            val added = mutableListOf<String>()
            try {
                withContext(Dispatchers.IO) {
                    read { bytes ->
                        ensureActive()
                        require(added.size < remaining)
                        added.add(storage.add(bytes))
                    }
                }
                if (added.isNotEmpty()) update(pages + added)
                if (added.size < expected) report(if (added.isEmpty()) failed else
                    "Added ${added.size} of $expected photos. Check the order and add missing photos again.")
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
    fun selected(uris: List<Uri>) {
        // Older document providers can ignore the requested maximum.
        if (uris.size > remaining) report("Choose up to $remaining more photos.")
        else if (uris.isNotEmpty()) add(expected = uris.size) { put ->
            for (uri in uris) {
                val bytes = try {
                    require(uri.scheme == "content")
                    requireNotNull(context.contentResolver.openInputStream(uri)).use {
                        PhotoCodec.fromStream(it, context.cacheDir)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    continue
                }
                put(bytes)
            }
        }
    }
    val single = rememberLauncherForActivityResult(PickVisualMedia()) { uri -> selected(listOfNotNull(uri)) }
    // Capture the current page list for every result, including a second
    // selection after removing or reordering pages.
    val multiple = rememberLauncherForActivityResult(PickMultipleVisualMedia(MAX_COOKBOOK_PAGES)) { uris ->
        selected(uris)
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
    val hasCamera = remember(context) {
        Intent(MediaStore.ACTION_IMAGE_CAPTURE).resolveActivity(context.packageManager) != null
    }
    // Only the first visit to an empty scanner can open a previously
    // authorized camera. Never prompt on entry or loop after cancellation.
    var entered by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        if (!entered) {
            entered = true
            if (hasCamera && pages.isEmpty() && !busy && capture == null && context.cameraAllowed()) takePhoto()
        }
        onPauseOrDispose {}
    }
    if (denied) Text(CAMERA_DENIED, color = MaterialTheme.colorScheme.error)
    Text(if (product) "Add up to four clear photos, starting with the front of the package. English text is read on this device."
        else "Add up to six cookbook pages or screenshots in reading order. English text is read on this device.")

    val strip = rememberScrollState()
    var previousSize by remember { mutableIntStateOf(pages.size) }
    LaunchedEffect(pages.size) {
        if (pages.size > previousSize) {
            withFrameNanos { }
            strip.scrollTo(strip.maxValue)
        }
        previousSize = pages.size
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(strip), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        pages.forEachIndexed { index, id ->
            key(id) {
                val bitmap by produceState<Bitmap?>(null) {
                    value = withContext(Dispatchers.IO) { runCatching { storage.bitmap(id, 480) }.getOrNull() }
                }
                val label = "Page ${index + 1}"
                Column(Modifier.width(120.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(120.dp, 160.dp).clip(RoundedCornerShape(18.dp))) {
                        Surface(Modifier.matchParentSize(), color = MaterialTheme.colorScheme.surfaceVariant) {}
                        bitmap?.let {
                            Image(it.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                        }
                        FilledIconButton({
                            storage.clear(listOf(id))
                            update(pages - id)
                        }, Modifier.align(Alignment.TopEnd), enabled = !busy,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = Color.Black.copy(alpha = .6f), contentColor = Color.White)) {
                            Icon(Icons.Default.Close, "Remove $label")
                        }
                    }
                    Text(label, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelLarge)
                    if (pages.size > 1) Row {
                        fun move(offset: Int) {
                            val next = pages.toMutableList()
                            next.add(index + offset, next.removeAt(index))
                            update(next)
                        }
                        IconButton({ move(-1) }, enabled = !busy && index > 0) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Move $label earlier")
                        }
                        IconButton({ move(1) }, enabled = !busy && index < pages.lastIndex) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Move $label later")
                        }
                    }
                }
            }
        }
        if (remaining > 0) {
            val scale = LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
            Surface(Modifier.width(144.dp * scale).heightIn(min = 160.dp),
                shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
                    val padding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    if (hasCamera) OutlinedButton(takePhoto, Modifier.fillMaxWidth(),
                        enabled = !busy, contentPadding = padding) { Text("Camera") }
                    FilledTonalButton({
                        runCatching {
                            val request = scanPhotoRequest(remaining)
                            if (remaining == 1) single.launch(request) else multiple.launch(request)
                        }.onFailure { report(failed) }
                    }, Modifier.fillMaxWidth(), enabled = !busy, contentPadding = padding) { Text("Photos") }
                }
            }
        }
    }
    if (remaining > 0 && !busy) SampleScan(pages.size, product) { render ->
        add { put -> put(render()) }
    }
}
