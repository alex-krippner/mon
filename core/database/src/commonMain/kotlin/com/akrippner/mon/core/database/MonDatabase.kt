package com.akrippner.mon.core.database

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.room.TypeConverters
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.akrippner.mon.core.database.converter.StringListConverter
import com.akrippner.mon.core.database.dao.ReadingDao
import com.akrippner.mon.core.database.dao.ReadingUsageDao
import com.akrippner.mon.core.database.dao.ReviewLogDao
import com.akrippner.mon.core.database.dao.SavedWordDao
import com.akrippner.mon.core.database.dao.SyncDao
import com.akrippner.mon.core.database.dao.UserDao
import com.akrippner.mon.core.database.entity.ReadingEntity
import com.akrippner.mon.core.database.entity.ReadingTokenEntity
import com.akrippner.mon.core.database.entity.ReadingUsageEntity
import com.akrippner.mon.core.database.entity.ReviewLogEntity
import com.akrippner.mon.core.database.entity.SavedWordEntity
import com.akrippner.mon.core.database.entity.SyncStateEntity
import com.akrippner.mon.core.database.entity.UserEntity
import kotlinx.coroutines.Dispatchers

@Database(
  entities =
    [
      UserEntity::class,
      ReadingEntity::class,
      ReadingTokenEntity::class,
      ReadingUsageEntity::class,
      SavedWordEntity::class,
      ReviewLogEntity::class,
      SyncStateEntity::class,
    ],
  version = 1,
)
@TypeConverters(StringListConverter::class)
@ConstructedBy(MonDatabaseConstructor::class)
abstract class MonDatabase : RoomDatabase() {
  abstract fun getUserDao(): UserDao

  abstract fun getReadingDao(): ReadingDao

  abstract fun getReadingUsageDao(): ReadingUsageDao

  abstract fun getSavedWordDao(): SavedWordDao

  abstract fun getReviewLogDao(): ReviewLogDao

  abstract fun getSyncDao(): SyncDao
}

@Suppress("KotlinNoActualForExpect")
expect object MonDatabaseConstructor : RoomDatabaseConstructor<MonDatabase> {
  override fun initialize(): MonDatabase
}

fun getRoomDatabase(builder: RoomDatabase.Builder<MonDatabase>): MonDatabase {
  return builder
    .setDriver(BundledSQLiteDriver())
    .setQueryCoroutineContext(Dispatchers.IO)
    .addMigrations(*MIGRATIONS)
    .build()
}
