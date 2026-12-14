package com.akrippner.mon.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One review of a saved word. Logs are written once and never changed, so syncing them never
 * conflicts; a word's schedule is computed from its logs (ADR 11). Logs stay when their word is
 * removed, so a word saved again keeps its history. No foreign key, as for saved words.
 *
 * @property id A UUID made on the device.
 * @property wordId The [SavedWordEntity] reviewed.
 * @property rating 1 Again, 2 Hard, 3 Good, 4 Easy.
 * @property reviewedAt Time of the review in milliseconds since epoch.
 * @property durationMs How long the answer took, or null.
 */
@Entity(tableName = "review_log", indices = [Index("wordId")])
data class ReviewLogEntity(
  @PrimaryKey val id: String,
  val wordId: String,
  val rating: Int,
  val reviewedAt: Long,
  val durationMs: Long?,
  val updatedAt: Long = reviewedAt,
  val deletedAt: Long? = null,
  val syncVersion: Long? = null,
  val dirty: Boolean = true,
)
