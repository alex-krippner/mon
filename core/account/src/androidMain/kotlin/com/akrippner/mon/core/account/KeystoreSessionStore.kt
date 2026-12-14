package com.akrippner.mon.core.account

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Android's session: the JSON encrypted with AES-GCM under a key that never leaves the Android
 * Keystore, in a file in `noBackupFilesDir`, so it is not copied to a backup it could not be
 * decrypted from anyway.
 */
internal class KeystoreSessionStore(private val file: File) : SessionStore {
  override suspend fun load(): StoredSession? =
    withContext(Dispatchers.IO) {
      try {
        if (!file.exists()) return@withContext null
        val bytes = file.readBytes()
        val iv = bytes.copyOfRange(0, IV_BYTES)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, iv))
        val json = cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
        Json.decodeFromString<StoredSession>(json)
      } catch (e: Exception) {
        // A key lost with a restore, or a damaged file: the user signs in again.
        null
      }
    }

  override suspend fun save(session: StoredSession) {
    withContext(Dispatchers.IO) {
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.ENCRYPT_MODE, key())
      val sealed =
        cipher.doFinal(Json.encodeToString(StoredSession.serializer(), session).encodeToByteArray())
      file.parentFile?.mkdirs()
      val temp = File(file.parentFile, "${file.name}.tmp")
      temp.writeBytes(cipher.iv + sealed)
      if (!temp.renameTo(file)) {
        file.delete()
        temp.renameTo(file)
      }
    }
  }

  override suspend fun clear() {
    withContext(Dispatchers.IO) { file.delete() }
  }

  private fun key(): SecretKey {
    val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let {
      return it
    }
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
    generator.init(
      KeyGenParameterSpec.Builder(
          KEY_ALIAS,
          KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .build()
    )
    return generator.generateKey()
  }

  private companion object {
    const val KEYSTORE = "AndroidKeyStore"
    const val KEY_ALIAS = "mon-session"
    const val TRANSFORMATION = "AES/GCM/NoPadding"
    const val IV_BYTES = 12
    const val TAG_BITS = 128
  }
}
