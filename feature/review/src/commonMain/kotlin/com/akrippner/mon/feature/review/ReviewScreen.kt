package com.akrippner.mon.feature.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import com.akrippner.mon.core.designsystem.NoticeTone
import com.akrippner.mon.core.designsystem.component.Button
import com.akrippner.mon.core.designsystem.component.ButtonSize
import com.akrippner.mon.core.designsystem.component.ButtonVariant
import com.akrippner.mon.core.designsystem.component.MonNotice
import com.akrippner.mon.core.designsystem.component.Scaffold
import com.akrippner.mon.core.designsystem.icon.Icon
import com.akrippner.mon.core.designsystem.theme.MonTheme
import com.akrippner.mon.core.model.data.ReviewRating
import com.akrippner.mon.core.model.data.SavedWord
import com.akrippner.mon.feature.review.generated.resources.Res
import com.akrippner.mon.feature.review.generated.resources.review_again
import com.akrippner.mon.feature.review.generated.resources.review_back
import com.akrippner.mon.feature.review.generated.resources.review_done_body
import com.akrippner.mon.feature.review.generated.resources.review_done_title
import com.akrippner.mon.feature.review.generated.resources.review_due_count
import com.akrippner.mon.feature.review.generated.resources.review_easy
import com.akrippner.mon.feature.review.generated.resources.review_empty_body
import com.akrippner.mon.feature.review.generated.resources.review_empty_title
import com.akrippner.mon.feature.review.generated.resources.review_error_load_failed
import com.akrippner.mon.feature.review.generated.resources.review_error_save_failed
import com.akrippner.mon.feature.review.generated.resources.review_good
import com.akrippner.mon.feature.review.generated.resources.review_hard
import com.akrippner.mon.feature.review.generated.resources.review_nothing_due
import com.akrippner.mon.feature.review.generated.resources.review_show_answer
import com.akrippner.mon.feature.review.generated.resources.review_title
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** One due word at a time: the word, then its answer, then how well it was remembered. */
@Composable
fun ReviewScreen(state: ReviewState, onIntent: (ReviewIntent) -> Unit) {
  Scaffold(
    title = stringResource(Res.string.review_title),
    subtitle =
      if (state.dueCount > 0) {
        pluralStringResource(Res.plurals.review_due_count, state.dueCount, state.dueCount)
      } else {
        null
      },
    navigationIcon = Icon.Core.ChevronLeft,
    navigationDescription = stringResource(Res.string.review_back),
    onNavigationClick = { onIntent(ReviewIntent.Back) },
  ) {
    Box(Modifier.fillMaxSize().padding(MonTheme.space.spacing10)) {
      val word = state.current
      when {
        state.isLoading ->
          CircularProgressIndicator(
            modifier = Modifier.align(Alignment.Center),
            color = MonTheme.colors.secondary,
          )
        state.error == ReviewError.LoadFailed ->
          MonNotice(
            title = stringResource(Res.string.review_error_load_failed),
            tone = NoticeTone.Error,
          )
        word == null -> Done(state)
        else -> Card(word, state, onIntent)
      }
    }
  }
}

@Composable
private fun Done(state: ReviewState) {
  Column(verticalArrangement = Arrangement.spacedBy(MonTheme.space.spacing5)) {
    if (state.total == 0) {
      Title(stringResource(Res.string.review_empty_title))
      Body(stringResource(Res.string.review_empty_body))
    } else {
      Title(stringResource(Res.string.review_done_title))
      Body(
        if (state.reviewedCount > 0) {
          pluralStringResource(
            Res.plurals.review_done_body,
            state.reviewedCount,
            state.reviewedCount,
          )
        } else {
          stringResource(Res.string.review_nothing_due)
        }
      )
    }
  }
}

@Composable
private fun Card(word: SavedWord, state: ReviewState, onIntent: (ReviewIntent) -> Unit) {
  Column(
    modifier = Modifier.fillMaxSize(),
    verticalArrangement = Arrangement.spacedBy(MonTheme.space.spacing5),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Spacer(Modifier.weight(1f))
    Text(
      text = word.surface,
      style = MonTheme.typography.headlineLarge,
      color = MonTheme.colors.textPrimary,
      textAlign = TextAlign.Center,
    )
    if (state.isRevealed) {
      Text(
        text = word.kana,
        style = MonTheme.typography.titleMedium,
        color = MonTheme.colors.textPrimary,
      )
      Body(word.gloss, center = true)
      Text(
        text =
          buildAnnotatedString {
            val sentence = word.sentence
            append(sentence.text.substring(0, sentence.wordStart))
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
              append(sentence.text.substring(sentence.wordStart, sentence.wordEnd))
            }
            append(sentence.text.substring(sentence.wordEnd))
          },
        style = MonTheme.typography.bodyMedium,
        color = MonTheme.colors.textPrimary,
        textAlign = TextAlign.Center,
      )
      word.note?.let { Body(it, center = true) }
    }
    Spacer(Modifier.weight(1f))
    if (state.error == ReviewError.SaveFailed) {
      MonNotice(
        title = stringResource(Res.string.review_error_save_failed),
        tone = NoticeTone.Error,
      )
    }
    if (!state.isRevealed) {
      Button(
        label = stringResource(Res.string.review_show_answer),
        onClick = { onIntent(ReviewIntent.Reveal) },
        size = ButtonSize.Large,
        modifier = Modifier.fillMaxWidth(),
      )
    } else {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MonTheme.space.spacing5),
      ) {
        RatingButton(ReviewRating.Again, Res.string.review_again, onIntent)
        RatingButton(ReviewRating.Hard, Res.string.review_hard, onIntent)
        RatingButton(ReviewRating.Good, Res.string.review_good, onIntent, primary = true)
        RatingButton(ReviewRating.Easy, Res.string.review_easy, onIntent)
      }
    }
  }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.RatingButton(
  rating: ReviewRating,
  label: org.jetbrains.compose.resources.StringResource,
  onIntent: (ReviewIntent) -> Unit,
  primary: Boolean = false,
) {
  Button(
    label = stringResource(label),
    onClick = { onIntent(ReviewIntent.Rate(rating)) },
    variant = if (primary) ButtonVariant.Primary else ButtonVariant.Secondary,
    modifier = Modifier.weight(1f),
  )
}

@Composable
private fun Title(text: String) {
  Text(text = text, style = MonTheme.typography.titleMedium, color = MonTheme.colors.textPrimary)
}

@Composable
private fun Body(text: String, center: Boolean = false) {
  Text(
    text = text,
    style = MonTheme.typography.bodyMedium,
    color = MonTheme.colors.textPrimary,
    textAlign = if (center) TextAlign.Center else null,
  )
}
