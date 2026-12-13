package com.georgevina.souschef

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ScanPickerFlowTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val storage by lazy { ScanPages(ui.activity) }
    private var pages by mutableStateOf(emptyList<String>())
    private var loading by mutableStateOf(false)
    private var message by mutableStateOf<String?>(null)

    private fun show(product: Boolean = false) {
        ui.setContent {
            Column {
                ScanInput(storage, pages, loading, { pages = it }, { loading = it }, { message = it }, product)
            }
        }
    }

    private fun pick(max: Int, vararg colors: Int, cancel: Boolean = false) {
        ui.onNodeWithText("Photos").performScrollTo().performClick()
        ui.runOnIdle {
            val activity = shadowOf(ui.activity)
            val request = activity.nextStartedActivityForResult.intent
            assertEquals(MediaStore.ACTION_PICK_IMAGES, request.action)
            assertEquals("image/*", request.type)
            assertEquals(max, request.getIntExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 1))
            if (max > 1) assertTrue(request.getBooleanExtra("android.provider.extra.PICK_IMAGES_IN_ORDER", false))
            val result = Intent()
            colors.forEach { color ->
                val uri = Uri.parse("content://fixture/${newId()}")
                val data = if (color == 0) byteArrayOf(7) else {
                    val image = Bitmap.createBitmap(40, 60, Bitmap.Config.ARGB_8888)
                    image.eraseColor(color)
                    try { PhotoCodec.encode(image) } finally { image.recycle() }
                }
                shadowOf(ui.activity.contentResolver).registerInputStream(uri, data.inputStream())
                if (max == 1) result.data = uri
                else if (result.clipData == null) result.clipData = ClipData.newRawUri("Page", uri)
                else result.clipData!!.addItem(ClipData.Item(uri))
            }
            activity.receiveResult(request, if (cancel) Activity.RESULT_CANCELED else Activity.RESULT_OK, result)
        }
        ui.waitUntil(8_000) { ui.waitForIdle(); !loading }
    }

    @Test fun orderedPagesKeepReadableNeighborsAndRejectOverLimitFallback() {
        show()
        pick(6, Color.RED, 0, Color.BLUE)
        assertTrue(message.orEmpty().contains("Added 2 of 3"))
        assertEquals(2, pages.size)
        val first = pages
        fun color(index: Int) = storage.bitmap(pages[index], 60).let {
            try { it.getPixel(10, 10) } finally { it.recycle() }
        }
        assertTrue(Color.red(color(0)) > 245)
        assertTrue(Color.blue(color(1)) > 245)
        pick(4, Color.GREEN, cancel = true)
        assertEquals(first, pages)
        pick(4, Color.GREEN, Color.BLUE, Color.RED, Color.RED, Color.RED)
        assertEquals(first, pages)
        assertTrue(message.orEmpty().contains("up to 4"))
        pick(4, Color.RED, Color.RED, Color.RED)
        assertEquals(5, pages.size)
        pick(1, Color.GREEN)
        assertEquals(6, pages.size)
        assertTrue(Color.green(color(5)) > 245)
        ui.onNodeWithText("Photos").assertDoesNotExist()
        ui.onNodeWithContentDescription("Remove Page 2").performScrollTo().performClick()
        assertEquals(first.first(), pages.first())
        assertFalse(pages.contains(first.last()))
        assertTrue(runCatching { storage.bitmap(first.last(), 60) }.isFailure)
        ui.onNodeWithText("Photos").assertIsEnabled()
    }

    @Test fun previouslyAuthorizedCameraOpensOnceAndCancelKeepsPhotosAvailable() {
        val host = ui.activity
        shadowOf(host.application).grantPermissions(android.Manifest.permission.CAMERA)
        val authority = host.packageName + ".camera"
        androidx.core.content.FileProvider().attachInfo(host, requireNotNull(host.packageManager.resolveContentProvider(authority, 0)))
        val camera = android.content.pm.ResolveInfo().apply {
            activityInfo = android.content.pm.ActivityInfo().apply {
                packageName = "test.camera"
                name = "Capture"
                applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = "test.camera" }
            }
        }
        @Suppress("DEPRECATION")
        shadowOf(host.packageManager).addResolveInfoForIntent(Intent(MediaStore.ACTION_IMAGE_CAPTURE), camera)
        val restore = androidx.compose.ui.test.junit4.StateRestorationTester(ui)
        restore.setContent {
            Column { ScanInput(storage, pages, loading, { pages = it }, { loading = it }, { message = it }) }
        }
        val activity = shadowOf(host)
        ui.runOnIdle {
            val intent = requireNotNull(activity.nextStartedActivityForResult).intent
            assertEquals(MediaStore.ACTION_IMAGE_CAPTURE, intent.action)
            val uri = requireNotNull(intent.getParcelableExtra(MediaStore.EXTRA_OUTPUT, Uri::class.java))
            assertEquals(host.packageName + ".camera", uri.authority)
            activity.receiveResult(intent, Activity.RESULT_CANCELED, null)
            assertFalse(java.io.File(host.cacheDir, "camera").listFiles().orEmpty().any { it.name == uri.lastPathSegment })
        }
        restore.emulateSavedInstanceStateRestore()
        ui.onNodeWithText("Photos").assertIsEnabled()
        ui.onNodeWithText("Camera").assertIsEnabled()
        assertTrue(pages.isEmpty())
        assertNull(activity.nextStartedActivityForResult)
    }

    @Test fun labelsLimitNewSelectionsWithoutDroppingALongerRestoredDraft() {
        val legacy = Bitmap.createBitmap(40, 60, Bitmap.Config.ARGB_8888)
        val image = try { PhotoCodec.encode(legacy) } finally { legacy.recycle() }
        pages = List(6) { storage.add(image) }
        show(product = true)
        ui.onNodeWithText("Photos").assertDoesNotExist()
        ui.onNodeWithText("Page 6").assertExists()
        for (index in 6 downTo 3) ui.onNodeWithContentDescription("Remove Page $index").performScrollTo().performClick()
        pick(2, Color.GREEN, Color.BLUE)
        assertEquals(4, pages.size)
        ui.onNodeWithText("Photos").assertDoesNotExist()
    }
}
