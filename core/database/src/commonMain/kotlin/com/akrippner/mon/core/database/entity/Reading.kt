package com.akrippner.mon.core.database.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Represents a reading material entry in the database.
 *
 * A reading is a text in one language with a translation in another, both provided by the user.
 *
 * @property id Unique identifier for the reading, a UUID generated on the device.
 * @property userId The [UserEntity] that owns the reading.
 * @property title A descriptive title for the reading entry.
 * @property text The original text content.
 * @property translation The translated version of the text.
 * @property sourceLanguage BCP-47 language tag of [text], e.g. "ja".
 * @property translationLanguage BCP-47 language tag of [translation], e.g. "en".
 * @property createdAt Creation time in milliseconds since epoch.
 * @property updatedAt Time of the last change the user made (synced), in milliseconds since epoch.
 *   Getting tokens is not a change: tokens stay on the device.
 * @property tokenizedWith Id of the tokenizer that produced the reading's tokens, e.g.
 *   `sudachi-core@20250825`. Null means the reading is still waiting for its tokens.
 * @property deletedAt Set when the reading was deleted: the row stays as a tombstone, without its
 *   text, until sync has told the other devices (ADR 10). Queries leave tombstones out.
 * @property syncVersion The server's version of the reading that this device last saw; null if it
 *   was never synced.
 * @property dirty True while the reading has a change the server has not got yet.
 */
@Entity(
  tableName = "reading",
  foreignKeys =
    [
      ForeignKey(
        entity = UserEntity::class,
        parentColumns = ["id"],
        childColumns = ["userId"],
        onDelete = ForeignKey.CASCADE,
      )
    ],
  indices = [Index("userId")],
)
data class ReadingEntity(
  @PrimaryKey val id: String,
  val userId: String,
  val title: String,
  val text: String,
  val translation: String,
  val sourceLanguage: String,
  val translationLanguage: String,
  val createdAt: Long,
  val updatedAt: Long,
  val tokenizedWith: String?,
  val deletedAt: Long? = null,
  val syncVersion: Long? = null,
  val dirty: Boolean = true,
)
