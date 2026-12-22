package com.xgeorge.cheki

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.xgeorge.cheki.core.ServerCode
import com.xgeorge.cheki.core.Session
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Ключи входа ФНС и код сервера. Зашифрованы ключом из Android Keystore, который нельзя достать с телефона. */
class Vault(context: Context) {
    private val prefs = context.getSharedPreferences("vault", Context.MODE_PRIVATE)

    @Synchronized
    fun load(account: Int): Session? = get("s$account", Session::fromJson)

    @Synchronized
    fun save(account: Int, session: Session) = put("s$account", session.toJson())

    @Synchronized
    fun server(): ServerCode? = get("server", ServerCode::parse)

    @Synchronized
    fun saveServer(code: ServerCode) = put("server", code.raw)

    private fun <T> get(name: String, read: (String) -> T?): T? {
        val s = prefs.getString(name, null) ?: return null
        return try {
            val b = Base64.decode(s, Base64.NO_WRAP)
            val c = Cipher.getInstance(ALGORITHM)
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, IV))
            read(String(c.doFinal(b, IV, b.size - IV)))
        } catch (e: Exception) {
            Journal.add("хранилище: ${e.javaClass.simpleName}")
            null
        }
    }

    /** commit, а не apply: новый ключ продления должен лечь на диск до следующего запроса. */
    private fun put(name: String, value: String) {
        val c = Cipher.getInstance(ALGORITHM)
        c.init(Cipher.ENCRYPT_MODE, key())
        val b = c.iv + c.doFinal(value.toByteArray())
        check(prefs.edit().putString(name, Base64.encodeToString(b, Base64.NO_WRAP)).commit()) { "ключ не записался" }
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build()
        )
        return g.generateKey()
    }

    private companion object {
        const val ALIAS = "cheki"
        const val ALGORITHM = "AES/GCM/NoPadding"
        const val IV = 12
    }
}
