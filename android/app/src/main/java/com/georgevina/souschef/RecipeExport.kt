package com.georgevina.souschef

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import java.io.Closeable
import java.io.File
import java.io.FileNotFoundException
import java.io.OutputStream
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val LIFETIME = 60 * 60 * 1000L
private fun directory(context: Context) = File(context.cacheDir, "recipe-backups")
private fun File.current(now: Long = System.currentTimeMillis()) =
    isFile && now - lastModified() in 0 until LIFETIME

// Schedule deletion again when the process restarts during the access window.
private fun File.expire() {
    val remaining = LIFETIME - (System.currentTimeMillis() - lastModified())
    if (remaining !in 1..LIFETIME) delete()
    else CoroutineScope(Dispatchers.IO).launch {
        delay(remaining)
        delete()
    }
}

// The share sheet gets read access only to the specific exported file.
// Recheck expiry even after process death, when the cleanup job is gone.
class RecipeBackupProvider : FileProvider() {
    override fun onCreate(): Boolean {
        val created = super.onCreate()
        val app = requireNotNull(context)
        CoroutineScope(Dispatchers.IO).launch {
            directory(app).listFiles()?.forEach { it.expire() }
        }
        return created
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val name = uri.lastPathSegment ?: throw FileNotFoundException()
        if (mode != "r" || !name.matches(Regex("[A-F0-9-]{36}\\.json")) ||
            !File(directory(requireNotNull(context)), name).current()) throw FileNotFoundException()
        return super.openFile(uri, mode) ?: throw FileNotFoundException()
    }
}

// Prepare once before leaving the app, just like the iOS share sheet.
// Only the random request ID goes in saved state. Never serialize the recipes.
internal class RecipeExport private constructor(
    val scope: String, val id: String, val name: String, val count: Int,
    val omitted: Int, private val file: File
) : Closeable {
    val warning get() = if (omitted == 0) "" else " Omitted $omitted " + if (omitted == 1) "photo." else "photos."

    fun save(open: () -> OutputStream) {
        check(file.current())
        file.inputStream().use { input -> open().use { input.copyTo(it) } }
    }

    fun chooser(context: Context): Intent {
        check(file.current())
        val uri = FileProvider.getUriForFile(context, context.packageName + ".backups", file, name)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            clipData = ClipData.newUri(context.contentResolver, name, uri)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Share recipe backup").putExtra(
            Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, MainActivity::class.java)))
    }

    override fun close() { file.delete() }

    companion object {
        fun create(context: Context, scope: String, rows: List<Recipe>, photo: (String) -> ByteArray?): RecipeExport {
            require(rows.isNotEmpty())
            val root = directory(context)
            check(root.isDirectory || root.mkdirs())
            val id = newId()
            val file = File(root, "$id.json")
            check(file.createNewFile())
            try {
                val omitted = RecipeBackup.write(rows, file.outputStream(), photo)
                file.expire()
                return RecipeExport(scope, id, "sous-chef-recipes-${LocalDate.now()}.json", rows.size, omitted, file)
            } catch (failure: Exception) {
                file.delete()
                throw failure
            }
        }
    }
}
