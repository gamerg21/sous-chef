package com.georgevina.souschef

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import androidx.core.database.sqlite.transaction
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

internal fun SQLiteDatabase.addPhotos() {
    execSQL("ALTER TABLE food ADD COLUMN photo TEXT")
    execSQL("CREATE TABLE photos (digest TEXT PRIMARY KEY NOT NULL, staged INTEGER, image BLOB NOT NULL)")
}

internal fun photoDigest(bytes: ByteArray) =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

// Drafts survive activity recreation. A committed photo and the item referencing
// it share a transaction. Keep images out of the normal list query and Bundles.
internal class Photos(private val db: SQLiteDatabase) {
    fun read(key: String) = db.rawQuery("SELECT image FROM photos WHERE digest=?", arrayOf(key))
        .use { if (it.moveToFirst()) it.getBlob(0) else null }

    fun stage(bytes: ByteArray): String {
        require(bytes.size in 1..PhotoCodec.MAX_BYTES)
        val key = photoDigest(bytes)
        db.insertWithOnConflict("photos", null, ContentValues().apply {
            put("digest", key)
            put("staged", System.currentTimeMillis())
            put("image", bytes)
        }, SQLiteDatabase.CONFLICT_IGNORE)
        db.execSQL("UPDATE photos SET staged=? WHERE digest=? AND staged IS NOT NULL",
            arrayOf<Any>(System.currentTimeMillis(), key))
        return key
    }

    // A stale edit can outlive the last committed reference to this
    // picture. Give it the same lifetime as a new, uncommitted photo.
    fun retainDraft(key: String?) {
        if (key != null) db.execSQL("UPDATE photos SET staged=? WHERE digest=?",
            arrayOf<Any>(System.currentTimeMillis(), key))
    }

    fun attach(key: String?) {
        if (key == null) return
        val found = db.update("photos", ContentValues().apply { putNull("staged") }, "digest=?", arrayOf(key))
        if (found != 1) throw android.database.SQLException("Missing image")
    }

    fun prune(items: List<Food>, recipes: List<Recipe>, now: Long = System.currentTimeMillis(),
              retained: Set<String> = emptySet()) {
        val live = items.mapNotNullTo(mutableSetOf()) { it.photo }
        recipes.mapNotNullTo(live) { it.photo }
        live.addAll(retained)
        val unused = db.rawQuery("SELECT digest FROM photos WHERE staged IS NULL OR staged < ?",
            arrayOf((now - 86_400_000).toString())).use { cursor ->
            buildList { while (cursor.moveToNext()) if (cursor.getString(0) !in live) add(cursor.getString(0)) }
        }
        if (unused.isNotEmpty()) db.transaction {
            unused.forEach { delete("photos", "digest=?", arrayOf(it)) }
        }
    }
}

internal object PhotoCodec {
    // Below the SQLite cursor window even on older devices.
    const val MAX_BYTES = 1_500_000
    private const val MAX_SIDE = 1600

    private fun BitmapFactory.Options.sample(limit: Int) {
        require(outWidth > 0 && outHeight > 0 && outWidth.toLong() * outHeight <= 100_000_000)
        inSampleSize = 1
        while (maxOf(outWidth, outHeight) / inSampleSize >= 2 * limit) inSampleSize *= 2
        inJustDecodeBounds = false
    }

    fun decode(bytes: ByteArray, limit: Int): Bitmap {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        options.sample(limit)
        return requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options))
    }

    fun fromStream(source: InputStream, cache: File): ByteArray {
        val file = File.createTempFile("import-", ".tmp", cache)
        try {
            file.outputStream().use { out ->
                val buffer = ByteArray(65536)
                var size = 0
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    size += count
                    require(size <= 64 * 1024 * 1024)
                    out.write(buffer, 0, count)
                }
            }
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, options)
            options.sample(MAX_SIDE)
            val orientation = runCatching {
                ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)
            }.getOrDefault(1)
            val bitmap = requireNotNull(BitmapFactory.decodeFile(file.path, options))
            return try { encode(bitmap, orientation) } finally { bitmap.recycle() }
        } finally {
            file.delete()
        }
    }

    fun encode(bitmap: Bitmap, orientation: Int = 1, maxSide: Int = MAX_SIDE, maxBytes: Int = MAX_BYTES): ByteArray {
        val scale = minOf(1f, maxSide.toFloat() / maxOf(bitmap.width, bitmap.height))
        val transform = Matrix().apply {
            setScale(scale, scale)
            when (orientation) {
                3, 4 -> postRotate(180f)
                5, 6 -> postRotate(90f)
                7, 8 -> postRotate(-90f)
            }
            if (orientation in listOf(2, 4, 5, 7)) postScale(-1f, 1f)
        }
        val fitted = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, transform, true)
        try {
            for (quality in listOf(80, 68, 55)) {
                val output = ByteArrayOutputStream()
                check(fitted.compress(Bitmap.CompressFormat.JPEG, quality, output))
                if (output.size() <= maxBytes) return output.toByteArray()
            }
            throw IllegalArgumentException("Photo too large")
        } finally {
            if (fitted !== bitmap) fitted.recycle()
        }
    }
}
