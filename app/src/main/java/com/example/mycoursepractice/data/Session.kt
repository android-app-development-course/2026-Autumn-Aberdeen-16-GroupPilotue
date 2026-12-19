package com.example.mycoursepractice.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Tokens are bound to this installation and the configured API origin. */
object Session {
    private const val alias = "gp.session.v1"
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("gp_api_session", Context.MODE_PRIVATE)

    fun migrate(ctx: Context) {
        ctx.getSharedPreferences("gp_profile", Context.MODE_PRIVATE).edit().remove("password").apply()
        ctx.getSharedPreferences("gp_session", Context.MODE_PRIVATE).edit().remove("logged_in").apply()
    }

    fun read(ctx: Context, origin: String): String? {
        val value = prefs(ctx).getString(origin, null) ?: return null
        return runCatching {
            val bytes = Base64.decode(value, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
            cipher.updateAAD(origin.toByteArray())
            String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8)
        }.getOrElse { clear(ctx); null }
    }

    fun write(ctx: Context, origin: String, token: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(origin.toByteArray())
        val encrypted = Base64.encodeToString(cipher.iv + cipher.doFinal(token.toByteArray()), Base64.NO_WRAP)
        check(prefs(ctx).edit().clear().putString(origin, encrypted).commit()) { "无法保存会话" }
    }

    fun clear(ctx: Context) { prefs(ctx).edit().clear().apply() }
}
