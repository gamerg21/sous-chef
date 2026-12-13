package com.georgevina.souschef

import android.graphics.Matrix
import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

// One serial camera executor per resume. Only coordinates and confirmed
// digits can cross to the UI, never pixels or an open frame.
internal class BarcodeAnalyzer(
    private val main: Executor,
    private val highlight: (BarcodeLine?) -> Unit,
    private val found: (String) -> Unit,
    private val failed: () -> Unit,
    private val clock: () -> Long = SystemClock::elapsedRealtime
) : ImageAnalysis.Analyzer {
    private val active = AtomicBoolean(true)
    private val frames = BarcodeFrames()
    private var nextFrameAt = 0L
    @Volatile private var sensorToView: Matrix? = null

    override fun getTargetCoordinateSystem() = ImageAnalysis.COORDINATE_SYSTEM_VIEW_REFERENCED

    override fun updateTransform(matrix: Matrix?) {
        sensorToView = matrix?.let(::Matrix)
    }

    fun stop() { active.set(false) }
    fun fail() { if (active.getAndSet(false)) failed() }

    override fun analyze(image: ImageProxy) {
        try {
            val now = clock()
            if (!active.get() || now < nextFrameAt) return
            nextFrameAt = now + 100L

            // The preview and analysis stream can have different aspect
            // ratios. Never select a product outside CameraX's viewport.
            val crop = image.cropRect
            require(!crop.isEmpty && crop.left >= 0 && crop.top >= 0 &&
                crop.right <= image.width && crop.bottom <= image.height)
            val y = image.planes.first()
            val buffer = y.buffer.slice()
            val offset = crop.top.toLong() * y.rowStride + crop.left.toLong() * y.pixelStride
            require(offset in 0L until buffer.limit().toLong())
            buffer.position(offset.toInt())
            val view = sensorToView
            var line: BarcodeLine? = null
            val code = frames.analyze(buffer, y.rowStride, y.pixelStride, crop.width(), crop.height(),
                image.imageInfo.rotationDegrees, now) { hit ->
                // The reader already returned buffer axes. Sensor-to-view
                // accounts for display rotation, zoom and preview padding.
                val toSensor = Matrix()
                if (view != null && image.imageInfo.sensorToBufferTransformMatrix.invert(toSensor)) {
                    val xy = floatArrayOf(hit.x1 + crop.left, hit.y1 + crop.top,
                        hit.x2 + crop.left, hit.y2 + crop.top)
                    toSensor.mapPoints(xy)
                    view.mapPoints(xy)
                    line = BarcodeLine(xy[0], xy[1], xy[2], xy[3])
                }
            }
            main.execute {
                if (code != null) {
                    if (active.getAndSet(false)) found(code)
                } else if (active.get()) {
                    highlight(line.takeIf { view === sensorToView })
                }
            }
        } catch (_: Exception) {
            main.execute { fail() }
        } finally {
            image.close()
        }
    }
}
