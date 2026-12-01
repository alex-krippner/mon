package com.akrippner.mon.core.data.internal

import java.util.UUID

internal actual fun nameBasedUuid(name: String): String =
  UUID.nameUUIDFromBytes(name.encodeToByteArray()).toString()
