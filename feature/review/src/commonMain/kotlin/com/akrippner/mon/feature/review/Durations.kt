package com.akrippner.mon.feature.review

import androidx.compose.runtime.Composable
import com.akrippner.mon.feature.review.generated.resources.Res
import com.akrippner.mon.feature.review.generated.resources.review_duration_days
import com.akrippner.mon.feature.review.generated.resources.review_duration_hours
import com.akrippner.mon.feature.review.generated.resources.review_duration_minutes
import com.akrippner.mon.feature.review.generated.resources.review_duration_months
import com.akrippner.mon.feature.review.generated.resources.review_duration_years
import com.akrippner.mon.feature.review.generated.resources.review_interval_days
import com.akrippner.mon.feature.review.generated.resources.review_interval_hours
import com.akrippner.mon.feature.review.generated.resources.review_interval_minutes
import com.akrippner.mon.feature.review.generated.resources.review_interval_months
import com.akrippner.mon.feature.review.generated.resources.review_interval_years
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

internal enum class DurationUnit {
  Minutes,
  Hours,
  Days,
  Months,
  Years,
}

/** A duration rounded to the largest unit that fits, such as 10 minutes, 3 days or 2 months. */
internal data class RoundedDuration(val amount: Int, val unit: DurationUnit)

/** Rounds [ms] to one unit: under an hour in minutes (at least 1), then hours, days, months. */
internal fun roundDuration(ms: Long): RoundedDuration {
  val minutes = (ms / 60_000.0).roundToInt().coerceAtLeast(1)
  if (minutes < 60) return RoundedDuration(minutes, DurationUnit.Minutes)
  val hours = (minutes / 60.0).roundToInt()
  if (hours < 24) return RoundedDuration(hours, DurationUnit.Hours)
  val days = (hours / 24.0).roundToInt()
  if (days < 30) return RoundedDuration(days, DurationUnit.Days)
  val months = (days / 30.0).roundToInt()
  if (months < 12) return RoundedDuration(months, DurationUnit.Months)
  return RoundedDuration((days / 365.0).roundToInt().coerceAtLeast(1), DurationUnit.Years)
}

/** The short form on a rating button, such as "3d". */
@Composable
internal fun shortDuration(ms: Long): String {
  val (amount, unit) = roundDuration(ms)
  val resource =
    when (unit) {
      DurationUnit.Minutes -> Res.string.review_interval_minutes
      DurationUnit.Hours -> Res.string.review_interval_hours
      DurationUnit.Days -> Res.string.review_interval_days
      DurationUnit.Months -> Res.string.review_interval_months
      DurationUnit.Years -> Res.string.review_interval_years
    }
  return stringResource(resource, amount)
}

/** The same duration in words, such as "3 days". */
@Composable
internal fun longDuration(ms: Long): String {
  val (amount, unit) = roundDuration(ms)
  val resource =
    when (unit) {
      DurationUnit.Minutes -> Res.plurals.review_duration_minutes
      DurationUnit.Hours -> Res.plurals.review_duration_hours
      DurationUnit.Days -> Res.plurals.review_duration_days
      DurationUnit.Months -> Res.plurals.review_duration_months
      DurationUnit.Years -> Res.plurals.review_duration_years
    }
  return pluralStringResource(resource, amount, amount)
}
