package com.akrippner.mon.feature.review

import kotlin.test.Test
import kotlin.test.assertEquals

class DurationsTest {
  private val minute = 60_000L
  private val hour = 60 * minute
  private val day = 24 * hour

  @Test
  fun eachDurationIsRoundedToTheLargestUnitThatFits() {
    assertEquals(RoundedDuration(1, DurationUnit.Minutes), roundDuration(0))
    assertEquals(RoundedDuration(10, DurationUnit.Minutes), roundDuration(10 * minute))
    assertEquals(RoundedDuration(1, DurationUnit.Hours), roundDuration(59 * minute + 50_000))
    assertEquals(RoundedDuration(3, DurationUnit.Hours), roundDuration(3 * hour))
    assertEquals(RoundedDuration(1, DurationUnit.Days), roundDuration(day))
    assertEquals(RoundedDuration(21, DurationUnit.Days), roundDuration(21 * day))
    assertEquals(RoundedDuration(2, DurationUnit.Months), roundDuration(61 * day))
    assertEquals(RoundedDuration(1, DurationUnit.Years), roundDuration(365 * day))
  }
}
