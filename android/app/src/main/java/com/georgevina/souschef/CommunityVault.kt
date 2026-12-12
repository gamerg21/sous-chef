package com.georgevina.souschef

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

internal interface CommunityStorage {
    fun load(): CommunityConnection?
    fun save(value: CommunityConnection)
    fun clear()
}

// A single optional account per installation, independent of all kitchen
// databases. Never persist a password, temporary JWT or refresh token.
internal class CommunityVault(context: Context, private val alias: String = "community-v1",
                              private val keySource: ((Boolean) -> SecretKey?)? = null) : CommunityStorage {
    private val file = AtomicFile(File(context.noBackupFilesDir, alias))
    private val store get() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(create: Boolean): SecretKey? {
        if (keySource != null) return keySource.invoke(create)
        val existing = store.getKey(alias, null) as? SecretKey
        if (existing != null || !create) return existing
        val params = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(params)
            generateKey()
        }
    }

    override fun load(): CommunityConnection? {
        if (!file.baseFile.exists()) return null
        val bytes = file.readFully()
        require(bytes.size in 29..65_536)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, requireNotNull(key(false)), GCMParameterSpec(128, bytes, 0, 12))
        val value = JSONObject(cipher.doFinal(bytes, 12, bytes.size - 12).toString(Charsets.UTF_8))
        return CommunityConnection(value.required("origin"), value.required("token"), value.cook(),
            value.getBoolean("moderator"))
    }

    override fun save(value: CommunityConnection) {
        val data = with(value.profile) {
            JSONObject().put("origin", value.origin).put("token", value.token).put("moderator", value.moderator)
                .put("id", id).put("name", name).put("bio", bio).put("recipeCount", recipes)
                .put("followerCount", followers).put("followingCount", follows)
        }.toString().toByteArray()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, requireNotNull(key(true)))
        val iv = cipher.iv.also { require(it.size == 12) }
        val encrypted = cipher.doFinal(data)
        val output = file.startWrite()
        try {
            output.write(iv)
            output.write(encrypted)
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    override fun clear() {
        file.delete()
        if (keySource == null) store.deleteEntry(alias)
        check(!file.baseFile.exists())
    }
}
