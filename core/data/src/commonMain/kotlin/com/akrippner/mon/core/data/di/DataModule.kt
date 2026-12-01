package com.akrippner.mon.core.data.di

import com.akrippner.mon.core.data.ReadingRepository
import com.akrippner.mon.core.data.ReviewRepository
import com.akrippner.mon.core.data.RoomReadingRepository
import com.akrippner.mon.core.data.RoomReviewRepository
import com.akrippner.mon.core.data.RoomVocabularyRepository
import com.akrippner.mon.core.data.UserRepository
import com.akrippner.mon.core.data.VocabularyRepository
import com.akrippner.mon.core.data.sync.LocalSyncStore
import com.akrippner.mon.core.data.sync.RoomSyncStore
import org.koin.dsl.module

val dataModule = module {
  single { UserRepository(get()) }
  single<ReadingRepository> { RoomReadingRepository(get(), get(), get()) }
  single<VocabularyRepository> { RoomVocabularyRepository(get(), get()) }
  single<ReviewRepository> { RoomReviewRepository(get(), get(), get()) }
  single<LocalSyncStore> { RoomSyncStore(get(), get()) }
}
