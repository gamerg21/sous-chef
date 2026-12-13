package com.georgevina.souschef

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import java.util.concurrent.Executors

internal const val CAMERA_DENIED = "Camera access is off. Allow it in app settings or choose a photo instead."

internal fun Context.cameraAllowed() =
    ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

// Once CAMERA is declared even the external TakePicture intent needs the
// permission. Only explicit camera actions invoke this launcher.
@Composable
internal fun rememberCameraAction(denied: () -> Unit, allowed: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val launch = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && context.cameraAllowed()) allowed() else denied()
    }
    return {
        if (context.cameraAllowed()) allowed()
        else try { launch.launch(Manifest.permission.CAMERA) }
        catch (_: RuntimeException) { denied() }
    }
}

@Composable
internal fun BarcodeCamera(onCode: (String) -> Unit, onFailure: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val main = remember(context) { ContextCompat.getMainExecutor(context) }
    val preview = remember(context) {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FIT_CENTER
            keepScreenOn = true
        }
    }
    val found by rememberUpdatedState(onCode)
    val failed by rememberUpdatedState(onFailure)
    var bound by remember { mutableStateOf(false) }
    var streaming by remember { mutableStateOf(false) }
    var analyzer by remember { mutableStateOf<BarcodeAnalyzer?>(null) }
    var line by remember { mutableStateOf<BarcodeLine?>(null) }

    LifecycleResumeEffect(preview, owner) {
        val session = BarcodeAnalyzer(main, { line = it }, { found(it) }, { failed() })
        analyzer = session
        val executor = Executors.newSingleThreadExecutor()
        var camera: LifecycleCameraController? = null
        val observer = Observer<PreviewView.StreamState> { streaming = it == PreviewView.StreamState.STREAMING }
        preview.previewStreamState.observe(owner, observer)
        try {
            check(context.cameraAllowed())
            val controller = LifecycleCameraController(context)
            camera = controller
            controller.setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
            controller.cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
            controller.imageAnalysisBackpressureStrategy = ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
            controller.imageAnalysisResolutionSelector = ResolutionSelector.Builder().setResolutionStrategy(
                ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
            ).build()
            controller.setImageAnalysisAnalyzer(executor, session)
            val initialized = controller.initializationFuture
            initialized.addListener({
                if (analyzer === session) try {
                    initialized.get()
                    check(controller.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA))
                    preview.controller = controller
                    controller.bindToLifecycle(owner)
                    bound = true
                } catch (_: Exception) { session.fail() }
            }, main)
        } catch (_: RuntimeException) { session.fail() }
        onPauseOrDispose {
            session.stop()
            analyzer = null
            bound = false
            line = null
            preview.previewStreamState.removeObserver(observer)
            streaming = false
            camera?.clearImageAnalysisAnalyzer()
            preview.controller = null
            camera?.unbind()
            executor.shutdown()
        }
    }
    // CameraX may retry device discovery on a cold start. Give the
    // rear preview its own window after binding, even on single-camera
    // devices. Stop camera remains available during both phases.
    LaunchedEffect(analyzer, bound, streaming) {
        val session = analyzer ?: return@LaunchedEffect
        val wasBound = bound
        if (!streaming) {
            delay(10_000)
            if (analyzer === session && bound == wasBound && !streaming) session.fail()
        }
    }
    Box(Modifier.fillMaxWidth().heightIn(max = 350.dp).aspectRatio(1.1f)
        .clip(RoundedCornerShape(24.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
        AndroidView(factory = { preview }, modifier = Modifier.fillMaxSize())
        if (!streaming) CircularProgressIndicator(color = Color.White)
        else line?.let { BarcodeHighlight(it) }
    }
}

@Composable
internal fun BarcodeHighlight(line: BarcodeLine) {
    Canvas(Modifier.fillMaxSize()) {
        val start = Offset(line.x1, line.y1)
        val end = Offset(line.x2, line.y2)
        drawLine(Color.Black.copy(alpha = .65f), start, end, 7.dp.toPx(), StrokeCap.Round)
        drawLine(Color(0xFF80F8AF), start, end, 3.dp.toPx(), StrokeCap.Round)
    }
}
