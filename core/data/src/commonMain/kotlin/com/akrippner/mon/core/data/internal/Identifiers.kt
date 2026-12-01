package com.akrippner.mon.core.data.internal

import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalUuidApi::class) internal fun newId(): String = Uuid.random().toString()

internal fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()

/**
 * The id of the word saved from [readingId] with [dictionaryForm]: the same on every device, so the
 * same word saved on two devices while offline is one synced record, not two that break the "one
 * word per reading" rule (ADR 10). A name-based UUID.
 */
internal fun savedWordId(readingId: String, dictionaryForm: String): String =
  nameBasedUuid("saved-word\u0000$readingId\u0000$dictionaryForm")

/** A name-based UUID (version 3) of [name]'s UTF-8 bytes. */
internal expect fun nameBasedUuid(name: String): String
