package dev.skyfall.portal.voice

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

/** One explicitly opted-in, local checkpoint. Not an outbox, and never stores a recipient. */
internal class RecoverableDraftStore(context: Context) {
    private val directory = context.noBackupFilesDir
    private val optIn = File(directory, "voice-draft-enabled")
    private val file = AtomicFile(File(directory, "voice-draft-v1"))

    val enabled: Boolean get() = synchronized(lock) { optIn.isFile }

    /** Call on a worker thread, like the other mutating methods. */
    fun setEnabled(value: Boolean): Boolean = synchronized(lock) {
        runCatching {
            if (value) {
                key(create = true)
                optIn.isFile || optIn.createNewFile()
            } else {
                val disabled = !optIn.exists() || optIn.delete()
                val erased = clear()
                val store = keystore()
                if (store.containsAlias(ALIAS)) store.deleteEntry(ALIAS)
                // Even if old ciphertext could not be erased, deleting the key makes it unreadable.
                disabled && (erased || !store.containsAlias(ALIAS))
            }
        }.getOrDefault(false)
    }

    fun save(text: String): Boolean = synchronized(lock) {
        if (!enabled || text.length > LIMIT) return@synchronized false
        if (text.isBlank()) return@synchronized clear()
        runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, checkNotNull(key(create = true)))
            val iv = cipher.iv
            check(iv.size == IV_SIZE)
            val sealed = cipher.doFinal(text.toByteArray(Charsets.UTF_8))
            val output = file.startWrite()
            try {
                output.write(VERSION)
                output.write(iv)
                output.write(sealed)
                file.finishWrite(output)
            } catch (e: Exception) {
                file.failWrite(output)
                throw e
            }
            true
        }.getOrDefault(false)
    }

    enum class WriteResult { SAVED, DIFFERENT_DRAFT, FAILED }

    /** Compare and write under the same lock as the opt-in setting. */
    fun checkpoint(expected: String, text: String): WriteResult = synchronized(lock) {
        if (!enabled) return@synchronized WriteResult.FAILED
        val existing = load()
        if (existing != null && existing != expected) return@synchronized WriteResult.DIFFERENT_DRAFT
        if (save(text)) WriteResult.SAVED else WriteResult.FAILED
    }

    fun clearIfMatches(text: String) = synchronized(lock) {
        load() == text && clear()
    }

    fun load(): String? = synchronized(lock) {
        if (!enabled) return@synchronized null
        val base = file.baseFile
        if (!base.exists() && !File(base.path + ".bak").exists()) return@synchronized null
        runCatching {
            val bytes = file.openRead().use { input ->
                val buffer = ByteArray(MAX_RECORD + 1)
                var count = 0
                while (count < buffer.size) {
                    val n = input.read(buffer, count, buffer.size - count)
                    if (n <= 0) break
                    count += n
                }
                check(count in (1 + IV_SIZE + TAG_SIZE)..MAX_RECORD)
                buffer.copyOf(count)
            }
            check(bytes[0].toInt() == VERSION)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val iv = bytes.copyOfRange(1, 1 + IV_SIZE)
            cipher.init(Cipher.DECRYPT_MODE, checkNotNull(key()), GCMParameterSpec(TAG_SIZE * 8, iv))
            cipher.doFinal(bytes, 1 + IV_SIZE, bytes.size - 1 - IV_SIZE)
                .toString(Charsets.UTF_8).also { check(it.isNotBlank() && it.length <= LIMIT) }
        }.getOrElse {
            throw VoiceProblem("Could not read the saved draft. It was kept. Try again or say discard saved draft.")
        }
    }

    fun clear(): Boolean = synchronized(lock) {
        runCatching {
            file.delete()
            val base = file.baseFile
            !base.exists() && !File(base.path + ".bak").exists() && !File(base.path + ".new").exists()
        }.getOrDefault(false)
    }

    private fun keystore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(create: Boolean = false): SecretKey? {
        val store = keystore()
        if (store.containsAlias(ALIAS)) return store.getKey(ALIAS, null) as SecretKey
        if (!create) return null
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    companion object {
        const val LIMIT = 600
        private val lock = Any()
        private const val ALIAS = "skyfall.voice.draft.v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val VERSION = 1
        private const val IV_SIZE = 12
        private const val TAG_SIZE = 16
        private const val MAX_RECORD = 1 + IV_SIZE + LIMIT * 3 + TAG_SIZE
    }
}
