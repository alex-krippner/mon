package com.akrippner.mon.core.account

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * The desktop's session: a JSON file that only the user can read (mode 600 where the file system
 * has POSIX permissions). The desktop has no keystore the app can use without asking.
 */
internal class FileSessionStore(private val file: File) : SessionStore {
  override suspend fun load(): StoredSession? =
    withContext(Dispatchers.IO) {
      try {
        if (file.exists()) Json.decodeFromString<StoredSession>(file.readText()) else null
      } catch (e: Exception) {
        null
      }
    }

  override suspend fun save(session: StoredSession) {
    withContext(Dispatchers.IO) {
      file.parentFile?.mkdirs()
      val temp = File(file.parentFile, "${file.name}.tmp")
      temp.delete()
      temp.createNewFile()
      ownerOnly(temp)
      temp.writeText(Json.encodeToString(StoredSession.serializer(), session))
      Files.move(
        temp.toPath(),
        file.toPath(),
        StandardCopyOption.REPLACE_EXISTING,
        StandardCopyOption.ATOMIC_MOVE,
      )
    }
  }

  override suspend fun clear() {
    withContext(Dispatchers.IO) { file.delete() }
  }

  private fun ownerOnly(file: File) {
    try {
      Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------"))
    } catch (e: UnsupportedOperationException) {
      file.setReadable(false, false)
      file.setReadable(true, true)
      file.setWritable(false, false)
      file.setWritable(true, true)
    }
  }
}
