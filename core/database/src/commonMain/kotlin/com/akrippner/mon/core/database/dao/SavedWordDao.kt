package com.akrippner.mon.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.akrippner.mon.core.database.entity.SavedWordEntity
import com.akrippner.mon.core.database.entity.SavedWordGroupRow
import kotlinx.coroutines.flow.Flow

/**
 * Access to the words the user saved from their readings. A removed word stays as a tombstone
 * (`deletedAt`) until sync has passed the removal on. The queries for screens show only words that
 * are not removed and whose reading is here and not deleted.
 */
@Dao
abstract class SavedWordDao {
  @Upsert protected abstract suspend fun upsert(word: SavedWordEntity)

  @Query("SELECT * FROM saved_word WHERE id = :id")
  protected abstract suspend fun getAnyById(id: String): SavedWordEntity?

  @Query(
    "SELECT * FROM saved_word WHERE readingId = :readingId AND dictionaryForm = :dictionaryForm"
  )
  protected abstract suspend fun getAnyByForm(
    readingId: String,
    dictionaryForm: String,
  ): SavedWordEntity?

  @Query("DELETE FROM saved_word WHERE id = :id")
  protected abstract suspend fun deleteRow(id: String)

  @Query("SELECT * FROM saved_word WHERE id = :id AND deletedAt IS NULL")
  abstract suspend fun getById(id: String): SavedWordEntity?

  /**
   * Saves the word unless the reading already has it, and returns the stored word either way, so
   * saving twice does nothing. A removed word with the same id comes back with the new data (and
   * keeps its review history, which is keyed by the id).
   */
  @Transaction
  open suspend fun saveIfAbsent(word: SavedWordEntity): SavedWordEntity {
    val sameForm = getAnyByForm(word.readingId, word.dictionaryForm)
    if (sameForm != null && sameForm.deletedAt == null) return sameForm
    // A tombstone with another id would block the unique (reading, form) index.
    if (sameForm != null && sameForm.id != word.id) deleteRow(sameForm.id)
    val stored =
      word.copy(deletedAt = null, dirty = true, syncVersion = getAnyById(word.id)?.syncVersion)
    upsert(stored)
    return stored
  }

  @Query(
    "UPDATE saved_word SET deletedAt = :now, updatedAt = :now, dirty = 1 " +
      "WHERE id = :id AND deletedAt IS NULL"
  )
  protected abstract suspend fun markDeleted(id: String, now: Long)

  /** Removes the word and returns it as it was, or null if it is gone. */
  @Transaction
  open suspend fun remove(id: String, now: Long): SavedWordEntity? {
    val word = getById(id) ?: return null
    markDeleted(id, now)
    return word
  }

  /**
   * Puts a removed word back, with its note. It replaces a word that was saved again with the same
   * dictionary form in the meantime.
   */
  @Transaction
  open suspend fun restore(word: SavedWordEntity, now: Long) {
    val sameForm = getAnyByForm(word.readingId, word.dictionaryForm)
    if (sameForm != null && sameForm.id != word.id) deleteRow(sameForm.id)
    val syncVersion = getAnyById(word.id)?.syncVersion
    upsert(word.copy(updatedAt = now, deletedAt = null, dirty = true, syncVersion = syncVersion))
  }

  @Query(
    "UPDATE saved_word SET note = :note, updatedAt = :now, dirty = 1 " +
      "WHERE id = :id AND deletedAt IS NULL"
  )
  abstract suspend fun setNote(id: String, note: String?, now: Long)

  /** The reading's words in the order they appear in the text. */
  @Query(
    "SELECT w.* FROM saved_word w JOIN reading r ON r.id = w.readingId " +
      "WHERE w.readingId = :readingId AND w.deletedAt IS NULL AND r.deletedAt IS NULL " +
      "ORDER BY w.textOffset + w.wordStart ASC"
  )
  abstract fun observeForReading(readingId: String): Flow<List<SavedWordEntity>>

  @Query(
    "SELECT COUNT(*) FROM saved_word w JOIN reading r ON r.id = w.readingId " +
      "WHERE w.readingId = :readingId AND w.deletedAt IS NULL AND r.deletedAt IS NULL"
  )
  abstract fun observeCount(readingId: String): Flow<Int>

  @Query(
    "SELECT * FROM saved_word WHERE readingId = :readingId AND dictionaryForm = :dictionaryForm " +
      "AND deletedAt IS NULL"
  )
  abstract fun observeByForm(readingId: String, dictionaryForm: String): Flow<SavedWordEntity?>

  /** Emits null once the word is removed. */
  @Query("SELECT * FROM saved_word WHERE id = :id AND deletedAt IS NULL")
  abstract fun observeById(id: String): Flow<SavedWordEntity?>

  /**
   * The user's saved words with their reading, readings most recently opened first (a reading that
   * was never opened counts from its creation), and each reading's newest word first.
   */
  @Query(
    """
    SELECT w.*, r.title AS readingTitle,
    COALESCE((SELECT MAX(u.usedAt) FROM reading_usage u WHERE u.readingId = r.id), r.createdAt)
      AS lastOpenedAt
    FROM saved_word w JOIN reading r ON r.id = w.readingId
    WHERE r.userId = :userId AND w.deletedAt IS NULL AND r.deletedAt IS NULL
    ORDER BY lastOpenedAt DESC, w.readingId ASC, w.savedAt DESC
  """
  )
  abstract fun observeGroupRows(userId: String): Flow<List<SavedWordGroupRow>>

  /** Every saved word the user can see, for review. */
  @Query(
    "SELECT w.* FROM saved_word w JOIN reading r ON r.id = w.readingId " +
      "WHERE r.userId = :userId AND w.deletedAt IS NULL AND r.deletedAt IS NULL " +
      "ORDER BY w.savedAt ASC"
  )
  abstract fun observeVisible(userId: String): Flow<List<SavedWordEntity>>
}
