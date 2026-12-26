package org.beachsync.proto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The secret of the listener's own station (docs/phone-station.md): whoever has it is the station. */
object StationSecret : SealedSecret("own-station")

/** The seed of the listener's identity (Identity.kt, docs/keys.md): whoever has it is that listener. */
object IdentitySecret : SealedSecret("identity")

/**
 * A 32-byte secret in the app's private files, encrypted with a key that never leaves the phone's Keystore (docs/keys.md), so a copy of the files is of no
 * use. It isn't in any backup: the 24 words are. Never log it, and never put it in a status, a link or a code.
 */
open class SealedSecret(private val name: String) {
    private fun file(ctx: Context) = File(ctx.filesDir, "$name.key")

    /** Out of the way but not gone, in place of one set aside before. */
    fun setAside(ctx: Context) { file(ctx).let { it.renameTo(File(ctx.filesDir, "$name.key.before")) } }

    fun exists(ctx: Context) = file(ctx).exists()

    /** The public key the file is for, without opening the secret, or null. */
    fun keyIn(ctx: Context): String? = runCatching { String(file(ctx).readBytes(), 2, 64) }.getOrNull()?.takeIf { HEX.matches(it) }

    /** [key] is the secret's public key, bound to the secret so that one can't be swapped for another. */
    fun save(ctx: Context, secret: String, key: String) {
        require(HEX.matches(secret) && HEX.matches(key))
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, wrapper()); updateAAD(key.toByteArray()) }
        val sealed = c.doFinal(secret.toByteArray())
        val tmp = File(ctx.filesDir, "$name.key.tmp")
        // On the storage itself before anything older is deleted: a phone that dies now must not lose both.
        tmp.outputStream().use { it.write(byteArrayOf(1, c.iv.size.toByte()) + key.toByteArray() + c.iv + sealed); it.fd.sync() }
        check(open(tmp)?.first == secret) { "$name: the secret did not read back" }   // before the listener is told it's kept
        check(tmp.renameTo(file(ctx))) { "$name: the secret could not be kept" }
    }

    /**
     * The secret and its public key, or null: there's none here, or the phone's Keystore has lost its key (a restore, a new screen lock on some phones).
     * The Keystore can be busy just after a start, so it's tried three times. Not on the main thread.
     */
    fun load(ctx: Context): Pair<String, String>? {
        val f = file(ctx)
        repeat(3) { i ->
            if (!f.exists()) return null
            open(f)?.let { return it }
            if (i < 2) Thread.sleep(400)
        }
        return null
    }

    private fun open(f: File): Pair<String, String>? = runCatching {
        val b = f.readBytes()
        val key = String(b, 2, 64)
        val iv = b.copyOfRange(66, 66 + b[1])
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, wrapper(), GCMParameterSpec(128, iv)); updateAAD(key.toByteArray()) }
        String(c.doFinal(b, 66 + iv.size, b.size - 66 - iv.size)) to key
    }.onFailure { Log.w("BeachSync", "$name: the secret can't be opened: ${it.javaClass.simpleName}") }.getOrNull()

    fun forget(ctx: Context) { file(ctx).delete() }

    @Synchronized
    private fun wrapper(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(name, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(name, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
    }

    private companion object { val HEX = Regex("^[0-9a-f]{64}$") }
}
