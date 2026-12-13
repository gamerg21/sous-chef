package com.georgevina.souschef

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*

// UPC-A can come back from an EAN-13 reader with a leading zero. Do not
// collapse UPC-E, EAN-8 or other independently sized identifiers.
internal fun stockedProduct(items: List<Food>, digits: String): Food? {
    if (digits.length !in 8..14) return null
    fun key(code: String) = if (code.length == 13) code.removePrefix("0") else code
    return items.asSequence().filter { !it.shopping && key(ProductLookup.digits(it.barcode)) == key(digits) }
        .maxByOrNull { it.createdAt }
}

internal data class ScannedProduct(val code: String, val product: Product? = null, val label: Boolean = false)

@Composable
internal fun BarcodeScanner(initial: String, items: List<Food>, close: () -> Unit, apply: (ScannedProduct) -> Unit) {
    val context = LocalContext.current
    val settings = remember { ProductSettings(context) }
    Dialog(onDismissRequest = close, properties = DialogProperties(
        usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false
    )) {
        BarcodeScanContent(initial, items, settings.enabled, close, apply) { code -> ProductLookup.lookup(code, settings) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BarcodeScanContent(initial: String, items: List<Food>, online: Boolean, close: () -> Unit,
                                apply: (ScannedProduct) -> Unit, lookup: suspend (String) -> Product) {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    var code by rememberSaveable { mutableStateOf(ProductLookup.digits(initial)) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var live by rememberSaveable { mutableStateOf(false) }
    var autoLookup by rememberSaveable { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    val latest by rememberUpdatedState(apply)
    val stock by rememberUpdatedState(items)
    val camera = rememberCameraAction({
        error = "Camera access is off. Allow it in app settings, choose a photo or type the digits."
    }) { live = true; error = null }

    fun accept(value: String, search: Boolean) {
        if (working || value.length !in 8..14) return
        live = false
        code = value
        error = null
        if (!search || !online) {
            latest(ScannedProduct(value))
            return
        }
        working = true
        scope.launch {
            try {
                val product = withContext(Dispatchers.IO) { lookup(value) }
                latest(ScannedProduct(value, product))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (stockedProduct(stock, value) != null) latest(ScannedProduct(value))
                else error = if (e is ProductMissing) "Product not found. Scan the label or add it by hand."
                    else "Couldn’t look up this product. Try again or add it by hand."
            } finally { working = false }
        }
    }
    fun detected(value: String, search: Boolean) {
        view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM
            else HapticFeedbackConstants.VIRTUAL_KEY)
        accept(value, search)
    }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().imePadding().widthIn(max = 600.dp).fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Scan a barcode", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold)
                TextButton(close) { Text("Cancel") }
            }
            key(live) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (live) {
                        BarcodeCamera({ if (live) detected(it, autoLookup) }, {
                            live = false
                            error = "Camera unavailable. Try again, choose a photo or type the digits."
                        })
                        Text("Center one barcode. Tap to focus or pinch to zoom.")
                        OutlinedButton({ live = false }, Modifier.fillMaxWidth()) { Text("Stop camera") }
                    } else if (working) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text("Reading product…")
                    } else {
                        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.primaryContainer) {
                            Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Icon(painterResource(R.drawable.barcode), null, Modifier.size(54.dp))
                                Text("Point the camera at the barcode on the package. Frames stay on this device.")
                                if (online) {
                                    Text("Scan & look up sends the digits to Open Food Facts and may load a package photo.",
                                        style = MaterialTheme.typography.bodySmall)
                                    Button({ autoLookup = true; camera() }, Modifier.fillMaxWidth()) { Text("Scan & look up") }
                                }
                                OutlinedButton({ autoLookup = false; camera() }, Modifier.fillMaxWidth()) {
                                    Text(if (online) "Scan offline" else "Start camera")
                                }
                            }
                        }
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (!live) {
                        OutlinedTextField(code, { code = ProductLookup.digits(it).take(15); error = null },
                            Modifier.fillMaxWidth(), label = { Text("Barcode digits") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            isError = code.length > 14, enabled = !working)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val valid = !working && code.length in 8..14
                            if (online) Button({ accept(code, true) }, enabled = valid) { Text("Look up") }
                            OutlinedButton({ accept(code, false) }, enabled = valid) {
                                Text(if (error == null) "Use barcode" else "Add by hand")
                            }
                        }
                        if (code.isNotEmpty() && code.length !in 8..14) Text("Enter 8–14 digits.")
                        PhotoInput("Scan from photo", working, { working = it },
                            { requireNotNull(ProductLookup.readBarcode(it)) }, { code = it; error = null }, barcode = true)
                        TextButton({ latest(ScannedProduct(code.takeIf { it.length in 8..14 }.orEmpty(), label = true)) },
                            enabled = !working) { Text(if (code.isEmpty()) "No barcode? Scan the label" else "Scan the label") }
                        if (online) Text("Product data © Open Food Facts contributors (ODbL).",
                            style = MaterialTheme.typography.bodySmall)
                        if (!working) SampleLiveBarcode { detected(it, false) }
                    }
                }
            }
        }
    }
}
