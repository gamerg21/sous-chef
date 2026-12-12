package com.georgevina.souschef

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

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
    var streaming by remember { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(false) }

    LifecycleResumeEffect(preview, owner) {
        resumed = true
        val active = AtomicBoolean(true)
        val executor = Executors.newSingleThreadExecutor()
        val frames = BarcodeFrames()
        var nextFrameAt = 0L
        var camera: LifecycleCameraController? = null
        val observer = Observer<PreviewView.StreamState> { streaming = it == PreviewView.StreamState.STREAMING }
        preview.previewStreamState.observe(owner, observer)
        fun fail() { if (active.getAndSet(false)) failed() }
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
            controller.setImageAnalysisAnalyzer(executor) { frame ->
                try {
                    val now = SystemClock.elapsedRealtime()
                    // The analyzer runs serially. Bound CPU use while waiting
                    // for a package without holding any frames for later.
                    if (active.get() && now >= nextFrameAt) {
                        nextFrameAt = now + 100L
                        val y = frame.planes.first()
                        val code = frames.analyze(y.buffer, y.rowStride, y.pixelStride, frame.width, frame.height,
                            frame.imageInfo.rotationDegrees, now)
                        if (code != null) main.execute {
                            if (active.getAndSet(false)) found(code)
                        }
                    }
                } catch (_: Exception) {
                    main.execute { fail() }
                } finally {
                    frame.close()
                }
            }
            val initialized = controller.initializationFuture
            initialized.addListener({
                if (active.get()) try {
                    initialized.get()
                    check(controller.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA))
                    preview.controller = controller
                    controller.bindToLifecycle(owner)
                } catch (_: Exception) { fail() }
            }, main)
        } catch (_: RuntimeException) { fail() }
        onPauseOrDispose {
            active.set(false)
            resumed = false
            preview.previewStreamState.removeObserver(observer)
            streaming = false
            camera?.clearImageAnalysisAnalyzer()
            preview.controller = null
            camera?.unbind()
            executor.shutdown()
        }
    }
    LaunchedEffect(resumed, streaming) {
        if (resumed && !streaming) {
            delay(10_000)
            if (resumed && !streaming) failed()
        }
    }
    Box(Modifier.fillMaxWidth().heightIn(max = 350.dp).aspectRatio(1.1f)
        .clip(RoundedCornerShape(24.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
        AndroidView(factory = { preview }, modifier = Modifier.fillMaxSize())
        if (!streaming) CircularProgressIndicator(color = Color.White)
    }
}
