package com.akrippner.mon.core.sync

import com.akrippner.mon.core.data.sync.remoteWins
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class RetryDelayTest {
  private val noJitter =
    object : Random() {
      override fun nextBits(bitCount: Int) = 0
    }

  @Test
  fun retriesStartAt30SecondsAndDoubleUpToTheInterval() {
    assertEquals(30.seconds, retryDelay(1, noJitter))
    assertEquals(60.seconds, retryDelay(2, noJitter))
    assertEquals(8.minutes, retryDelay(5, noJitter))
    assertEquals(15.minutes, retryDelay(6, noJitter))
    assertEquals(15.minutes, retryDelay(100, noJitter))
  }

  @Test
  fun jitterOnlyShortensTheWait() {
    repeat(100) {
      val delay = retryDelay(1)
      assertTrue(delay > 23.seconds && delay <= 30.seconds, "$delay")
    }
  }

  @Test
  fun theLaterChangeWins_thenADelete_thenTheServer() {
    assertTrue(remoteWins(2, false, 1, false))
    assertFalse(remoteWins(1, false, 2, false))
    assertTrue(remoteWins(1, true, 1, false))
    assertFalse(remoteWins(1, false, 1, true))
    assertTrue(remoteWins(1, false, 1, false))
  }
}
