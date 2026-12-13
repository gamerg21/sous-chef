package com.georgevina.souschef

import android.content.Context
import android.graphics.Bitmap
import android.util.AtomicFile
import com.googlecode.tesseract.android.TessBaseAPI
import com.googlecode.tesseract.android.TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// Cookbook pages and labels are private, disposable inputs. Keep them separate from
// recipe photos and FileProvider's camera output directory.
internal class ScanPages(private val context: Context) {
    private val directory = File(context.cacheDir, "recipe-pages")
    private fun file(key: String): File {
        require(key.matches(Regex("[A-F0-9-]{36}")))
        return File(directory, "$key.jpg")
    }
    fun add(jpeg: ByteArray): String {
        directory.mkdirs()
        val key = newId()
        file(key).writeBytes(jpeg)
        return key
    }
    fun clear(keys: List<String>) { keys.forEach { file(it).delete() } }
    fun prune(now: Long = System.currentTimeMillis()) {
        directory.listFiles()?.filter { it.lastModified() < now - 86_400_000L }?.forEach { it.delete() }
    }
    fun bitmap(key: String, size: Int) = PhotoCodec.decode(file(key).readBytes(), size)
    suspend fun read(keys: List<String>, product: Boolean = false) = RecipeScanner.read(context, keys, this, product)
}

private object RecipeScanner {
    private val mutex = Mutex()

    private fun model(context: Context): File {
        val root = File(context.noBackupFilesDir, "ocr-eng-7d4322bd")
        val data = File(root, "tessdata").apply { mkdirs() }
        val model = AtomicFile(File(data, "eng.traineddata"))
        if (!model.baseFile.exists()) {
            val stream = model.startWrite()
            try {
                context.assets.open("tessdata/eng.traineddata").use { it.copyTo(stream) }
                model.finishWrite(stream)
            } catch (e: Exception) {
                model.failWrite(stream)
                throw e
            }
        }
        return root
    }

    suspend fun read(context: Context, keys: List<String>, pages: ScanPages, product: Boolean): String = mutex.withLock {
        require(keys.size in 1..MAX_COOKBOOK_PAGES)
        val ocr = TessBaseAPI()
        try {
            check(ocr.init(model(context).absolutePath, "eng"))
            ocr.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
            val result = mutableListOf<String>()
            for ((index, key) in keys.withIndex()) {
                currentCoroutineContext().ensureActive()
                val bitmap = pages.bitmap(key, 1600)
                try {
                    val text = if (product) {
                        ocr.setImage(bitmap)
                        ocr.getUTF8Text()?.trim().orEmpty()
                    } else page(ocr, bitmap, index == 0)
                    if (!text.any(Char::isLetter)) throw RecipeReadError("No text found on page ${index + 1}. Try a closer, well-lit photo.")
                    result.add(text)
                } finally {
                    ocr.clear()
                    bitmap.recycle()
                }
            }
            currentCoroutineContext().ensureActive()
            result.joinToString("\n\n")
        } finally { ocr.recycle() }
    }

    private fun page(ocr: TessBaseAPI, bitmap: Bitmap, first: Boolean): String {
        ocr.setImage(bitmap)
        val raw = ocr.getUTF8Text()?.trim().orEmpty()
        if (raw.isBlank()) return ""
        val iterator = ocr.resultIterator ?: return raw
        val rows = mutableListOf<ScanLine>()
        try {
            iterator.begin()
            do {
                val text = iterator.getUTF8Text(RIL_TEXTLINE) ?: continue
                val box = iterator.getBoundingRect(RIL_TEXTLINE) ?: continue
                val w = bitmap.width.toFloat()
                val h = bitmap.height.toFloat()
                rows.add(ScanLine(text, box.left / w, box.top / h, box.right / w, box.bottom / h))
            } while (iterator.next(RIL_TEXTLINE))
        } finally { iterator.delete() }
        return ScannedRecipe.arrange(rows, first, raw)
    }
}
