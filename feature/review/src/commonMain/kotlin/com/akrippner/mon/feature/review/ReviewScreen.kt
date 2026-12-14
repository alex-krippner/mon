package com.akrippner.mon.feature.review

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.akrippner.mon.core.designsystem.NoticeTone
import com.akrippner.mon.core.designsystem.PillSize
import com.akrippner.mon.core.designsystem.PillVariant
import com.akrippner.mon.core.designsystem.component.MonAnglerArt
import com.akrippner.mon.core.designsystem.component.MonNotice
import com.akrippner.mon.core.designsystem.component.Scaffold
import com.akrippner.mon.core.designsystem.component.YomuPillButton
import com.akrippner.mon.core.designsystem.icon.Icon
import com.akrippner.mon.core.designsystem.icon.MonIcon
import com.akrippner.mon.core.designsystem.stateLayer
import com.akrippner.mon.core.designsystem.theme.MonTheme
import com.akrippner.mon.core.model.data.ReviewRating
import com.akrippner.mon.core.ui.vocabulary.SentenceWithWord
import com.akrippner.mon.feature.review.generated.resources.Res
import com.akrippner.mon.feature.review.generated.resources.review_again
import com.akrippner.mon.feature.review.generated.resources.review_back
import com.akrippner.mon.feature.review.generated.resources.review_back_to_vocabulary
import com.akrippner.mon.feature.review.generated.resources.review_dictionary_form
import com.akrippner.mon.feature.review.generated.resources.review_done_body
import com.akrippner.mon.feature.review.generated.resources.review_done_title
import com.akrippner.mon.feature.review.generated.resources.review_due_count
import com.akrippner.mon.feature.review.generated.resources.review_easy
import com.akrippner.mon.feature.review.generated.resources.review_empty_body
import com.akrippner.mon.feature.review.generated.resources.review_empty_title
import com.akrippner.mon.feature.review.generated.resources.review_error_load_failed
import com.akrippner.mon.feature.review.generated.resources.review_error_load_failed_body
import com.akrippner.mon.feature.review.generated.resources.review_error_save_failed
import com.akrippner.mon.feature.review.generated.resources.review_good
import com.akrippner.mon.feature.review.generated.resources.review_hard
import com.akrippner.mon.feature.review.generated.resources.review_key_space
import com.akrippner.mon.feature.review.generated.resources.review_keys_hint
import com.akrippner.mon.feature.review.generated.resources.review_next_review_in
import com.akrippner.mon.feature.review.generated.resources.review_note
import com.akrippner.mon.feature.review.generated.resources.review_nothing_due
import com.akrippner.mon.feature.review.generated.resources.review_nothing_due_title
import com.akrippner.mon.feature.review.generated.resources.review_progress
import com.akrippner.mon.feature.review.generated.resources.review_rating_description
import com.akrippner.mon.feature.review.generated.resources.review_ratings
import com.akrippner.mon.feature.review.generated.resources.review_saved_from
import com.akrippner.mon.feature.review.generated.resources.review_show_answer
import com.akrippner.mon.feature.review.generated.resources.review_show_in_reading
import com.akrippner.mon.feature.review.generated.resources.review_title
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** From this width the card is centred, the ratings sit in one row and keys are shown. */
private val WIDE_LAYOUT = 600.dp

/** The widest the card gets. */
private val MAX_CARD_WIDTH = 560.dp

/** Phone: the area under the card is fixed, so Show answer and the ratings stay under the thumb. */
private val ACTION_AREA_HEIGHT = 112.dp

private val BUTTON_HEIGHT = 52.dp

private val japanese = LocaleList("ja")

/**
 * One due word at a time: the word in its sentence, then its answer, then how well it was known.
 */
@Composable
fun ReviewScreen(state: ReviewState, onIntent: (ReviewIntent) -> Unit) {
  val word = state.current
  val inSession = !state.isLoading && state.error != ReviewError.LoadFailed && word != null
  val caughtUp =
    !state.isLoading &&
      state.error != ReviewError.LoadFailed &&
      word == null &&
      state.reviewedCount > 0
  Scaffold(
    title = stringResource(Res.string.review_title),
    subtitle =
      if (inSession) {
        pluralStringResource(Res.plurals.review_due_count, state.dueCount, state.dueCount)
      } else {
        null
      },
    navigationIcon = Icon.Core.ChevronLeft,
    navigationDescription = stringResource(Res.string.review_back),
    onNavigationClick = { onIntent(ReviewIntent.Back) },
  ) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
      val wide = maxWidth >= WIDE_LAYOUT
      Column(Modifier.fillMaxSize()) {
        if (inSession || caughtUp) SessionProgress(if (inSession) state.progress else 1f)
        when {
          state.isLoading ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
              CircularProgressIndicator(color = MonTheme.colors.secondary)
            }
          state.error == ReviewError.LoadFailed ->
            EndState(
              title = stringResource(Res.string.review_error_load_failed),
              body = stringResource(Res.string.review_error_load_failed_body),
              isError = true,
              nextReviewInMs = null,
              onIntent = onIntent,
            )
          word == null -> Finished(state, onIntent)
          else -> Session(word, state, wide, onIntent)
        }
      }
    }
  }
}

@Composable
private fun SessionProgress(progress: Float) {
  val label = stringResource(Res.string.review_progress)
  Box(
    Modifier.fillMaxWidth()
      .height(3.dp)
      .background(MonTheme.colors.vocabEntry.background)
      .semantics {
        contentDescription = label
        progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
      }
  ) {
    Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(MonTheme.colors.secondary))
  }
}

@Composable
private fun Finished(state: ReviewState, onIntent: (ReviewIntent) -> Unit) {
  when {
    state.total == 0 ->
      EndState(
        title = stringResource(Res.string.review_empty_title),
        body = stringResource(Res.string.review_empty_body),
        isError = false,
        nextReviewInMs = null,
        onIntent = onIntent,
      )
    state.reviewedCount > 0 ->
      EndState(
        title = stringResource(Res.string.review_done_title),
        body =
          pluralStringResource(
            Res.plurals.review_done_body,
            state.reviewedCount,
            state.reviewedCount,
          ),
        isError = false,
        nextReviewInMs = state.nextReviewInMs,
        onIntent = onIntent,
      )
    else ->
      EndState(
        title = stringResource(Res.string.review_nothing_due_title),
        body = stringResource(Res.string.review_nothing_due),
        isError = false,
        nextReviewInMs = state.nextReviewInMs,
        onIntent = onIntent,
      )
  }
}

/** The end of a session, or why there is none: a picture, a title, a line and the way back. */
@Composable
private fun EndState(
  title: String,
  body: String,
  isError: Boolean,
  nextReviewInMs: Long?,
  onIntent: (ReviewIntent) -> Unit,
) {
  val colors = MonTheme.colors
  val typography = MonTheme.typography
  Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Alignment.TopCenter) {
    Column(
      Modifier.widthIn(max = MAX_CARD_WIDTH)
        .fillMaxWidth()
        .padding(start = 39.dp, end = 39.dp, top = 48.dp, bottom = 24.dp)
    ) {
      if (isError) {
        MonIcon(id = Icon.Core.ErrorCircle, primaryColor = colors.error, requiredSize = 32.dp)
      } else {
        MonAnglerArt()
      }
      Text(
        text = title,
        style = typography.titleMedium,
        color = colors.textPrimary,
        modifier =
          Modifier.padding(top = 20.dp).semantics {
            heading()
            liveRegion = LiveRegionMode.Polite
          },
      )
      Text(
        text = body,
        style = typography.bodyMedium.copy(lineHeight = 22.sp),
        color = colors.textPrimary,
        modifier = Modifier.padding(top = 10.dp),
      )
      if (nextReviewInMs != null) {
        Row(
          modifier = Modifier.padding(top = 16.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          MonIcon(id = Icon.Core.Schedule, primaryColor = colors.textPrimary, requiredSize = 18.dp)
          Text(
            text = stringResource(Res.string.review_next_review_in, longDuration(nextReviewInMs)),
            style = typography.labelMedium,
            color = colors.textPrimary,
          )
        }
      }
      YomuPillButton(
        label = stringResource(Res.string.review_back_to_vocabulary),
        variant = PillVariant.Outline,
        size = PillSize.Large,
        onClick = { onIntent(ReviewIntent.Back) },
        modifier = Modifier.padding(top = 28.dp),
      )
    }
  }
}

@Composable
private fun Session(
  word: ReviewWord,
  state: ReviewState,
  wide: Boolean,
  onIntent: (ReviewIntent) -> Unit,
) {
  val focus = remember { FocusRequester() }
  // Asked again whenever the focused button may have gone: the layout, the side or the word
  // changed.
  LaunchedEffect(wide, state.isRevealed, word.word.id) { focus.requestFocus() }
  // Space shows the answer and 1 to 4 rate, wherever the focus is on the screen.
  val keys =
    Modifier.focusRequester(focus).focusable().onPreviewKeyEvent { event ->
      if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
      if (!state.isRevealed) {
        if (event.key == Key.Spacebar) {
          onIntent(ReviewIntent.Reveal)
          true
        } else {
          false
        }
      } else {
        val rating = ratingForKey(event.key) ?: return@onPreviewKeyEvent false
        onIntent(ReviewIntent.Rate(rating))
        true
      }
    }

  if (wide) {
    Box(
      keys.fillMaxSize().verticalScroll(rememberScrollState()),
      contentAlignment = Alignment.TopCenter,
    ) {
      Column(
        Modifier.widthIn(max = MAX_CARD_WIDTH)
          .fillMaxWidth()
          .padding(start = 24.dp, end = 24.dp, top = 40.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        Card(word, state.isRevealed, wide = true, onIntent = onIntent)
        SaveFailed(state)
        if (state.isRevealed) {
          Ratings(word, enabled = !state.isSaving, wide = true, onIntent = onIntent)
        } else {
          ShowAnswerButton(showKey = true, onClick = { onIntent(ReviewIntent.Reveal) })
        }
        Text(
          text = stringResource(Res.string.review_keys_hint),
          style = MonTheme.typography.labelSmall,
          color = MonTheme.colors.inkSoft,
        )
      }
    }
  } else {
    Column(
      keys.fillMaxSize().padding(horizontal = 39.dp, vertical = 16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Card(
        word,
        state.isRevealed,
        wide = false,
        onIntent = onIntent,
        modifier = Modifier.weight(1f),
      )
      SaveFailed(state)
      Box(
        Modifier.fillMaxWidth().height(ACTION_AREA_HEIGHT),
        contentAlignment = Alignment.BottomCenter,
      ) {
        if (state.isRevealed) {
          Ratings(word, enabled = !state.isSaving, wide = false, onIntent = onIntent)
        } else {
          ShowAnswerButton(showKey = false, onClick = { onIntent(ReviewIntent.Reveal) })
        }
      }
    }
  }
}

private fun ratingForKey(key: Key): ReviewRating? =
  when (key) {
    Key.One,
    Key.NumPad1 -> ReviewRating.Again
    Key.Two,
    Key.NumPad2 -> ReviewRating.Hard
    Key.Three,
    Key.NumPad3 -> ReviewRating.Good
    Key.Four,
    Key.NumPad4 -> ReviewRating.Easy
    else -> null
  }

@Composable
private fun SaveFailed(state: ReviewState) {
  if (state.error == ReviewError.SaveFailed) {
    Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
      MonNotice(
        title = stringResource(Res.string.review_error_save_failed),
        tone = NoticeTone.Error,
      )
    }
  }
}

/**
 * The card: the word with its kana above it, where it was saved from and its sentence; once
 * revealed, the meaning, the dictionary form, the note and a way into the reading. The kana's space
 * is kept on the question side, so the word does not move when the answer shows.
 */
@Composable
private fun Card(
  word: ReviewWord,
  revealed: Boolean,
  wide: Boolean,
  onIntent: (ReviewIntent) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MonTheme.colors
  val typography = MonTheme.typography
  val saved = word.word
  val scroll = if (wide) Modifier else Modifier.verticalScroll(rememberScrollState())
  Column(
    modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(colors.vocabEntry.background)
      .then(scroll)
      .padding(if (wide) 24.dp else 16.dp)
  ) {
    Box(Modifier.heightIn(min = 64.dp), contentAlignment = Alignment.BottomStart) {
      Column(horizontalAlignment = Alignment.CenterHorizontally) {
        val kanaStyle =
          typography.labelMedium.copy(
            fontSize = if (wide) 14.sp else 12.sp,
            color = colors.secondary,
            localeList = japanese,
          )
        if (revealed) {
          Text(text = saved.kana, style = kanaStyle)
        } else {
          Text(
            text = saved.kana,
            style = kanaStyle,
            modifier = Modifier.alpha(0f).clearAndSetSemantics {},
          )
        }
        Text(
          text = saved.surface,
          style =
            TextStyle(
              fontSize = wordSize(saved.surface, wide),
              lineHeight = 1.2.em,
              fontWeight = FontWeight.Normal,
              color = colors.textPrimary,
              localeList = japanese,
            ),
        )
      }
    }
    word.readingTitle?.let { title ->
      Text(
        text = stringResource(Res.string.review_saved_from, title),
        style = typography.labelSmall.copy(localeList = japanese),
        color = colors.inkSoft,
        modifier = Modifier.padding(top = 12.dp),
      )
    }
    SentenceWithWord(
      sentence = saved.sentence,
      wordStyle = SpanStyle(fontWeight = FontWeight.Bold, color = colors.secondary),
      maxLines = Int.MAX_VALUE,
      style =
        typography.bodyMedium.copy(
          fontWeight = FontWeight.Normal,
          fontSize = if (wide) 16.sp else 14.sp,
          lineHeight = if (wide) 26.sp else 22.sp,
          color = colors.textPrimary,
        ),
      modifier = Modifier.padding(top = if (word.readingTitle != null) 6.dp else 12.dp),
    )
    if (revealed) Answer(word, wide, onIntent)
  }
}

@Composable
private fun Answer(word: ReviewWord, wide: Boolean, onIntent: (ReviewIntent) -> Unit) {
  val colors = MonTheme.colors
  val typography = MonTheme.typography
  val saved = word.word
  Box(
    Modifier.padding(vertical = 16.dp)
      .fillMaxWidth()
      .height(1.dp)
      .background(colors.textPrimary.copy(alpha = 0.18f))
  )
  Text(
    text = saved.gloss,
    // Read out when the answer appears, as the button that showed it is gone.
    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    style = (if (wide) typography.bodyLarge else typography.bodyMedium).copy(lineHeight = 20.sp),
    color = colors.textPrimary,
  )
  if (saved.dictionaryForm != saved.surface) {
    val line = stringResource(Res.string.review_dictionary_form, saved.dictionaryForm)
    val start = line.lastIndexOf(saved.dictionaryForm)
    Text(
      text =
        buildAnnotatedString {
          append(line)
          if (start >= 0) {
            addStyle(
              SpanStyle(fontWeight = FontWeight.Medium),
              start,
              start + saved.dictionaryForm.length,
            )
          }
        },
      style = typography.bodySmall.copy(lineHeight = 18.sp, localeList = japanese),
      color = colors.textPrimary,
      modifier = Modifier.padding(top = 8.dp),
    )
  }
  saved.note?.let { note ->
    Text(
      text = stringResource(Res.string.review_note, note),
      style = typography.bodySmall.copy(fontWeight = FontWeight.Normal, lineHeight = 18.sp),
      color = colors.secondary,
      modifier = Modifier.padding(top = 8.dp),
    )
  }
  Box(
    Modifier.padding(top = 4.dp)
      .offset(x = (-8).dp)
      .heightIn(min = if (wide) 40.dp else 44.dp)
      .clickable(role = Role.Button) { onIntent(ReviewIntent.ShowInReading) }
      .padding(horizontal = 8.dp),
    contentAlignment = Alignment.CenterStart,
  ) {
    Text(
      text = stringResource(Res.string.review_show_in_reading),
      style = typography.labelMedium,
      color = colors.secondary,
    )
  }
}

/** 36 sp up to 6 characters, 30 up to 8 and 24 beyond, so a 10-character word fits one line. */
private fun wordSize(surface: String, wide: Boolean) =
  when {
    surface.length <= 6 -> if (wide) 45.sp else 36.sp
    surface.length <= 8 -> if (wide) 36.sp else 30.sp
    else -> if (wide) 30.sp else 24.sp
  }

@Composable
private fun ShowAnswerButton(showKey: Boolean, onClick: () -> Unit) {
  val colors = MonTheme.colors
  val shape = RoundedCornerShape(percent = 50)
  val interactionSource = remember { MutableInteractionSource() }
  Row(
    Modifier.fillMaxWidth()
      .height(BUTTON_HEIGHT)
      .stateLayer(interactionSource, shape)
      .clip(shape)
      .background(colors.secondary)
      .clickable(
        interactionSource = interactionSource,
        indication = null,
        role = Role.Button,
        onClick = onClick,
      ),
    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (showKey) KeyCap(stringResource(Res.string.review_key_space), colors.surfaceRaised)
    Text(
      text = stringResource(Res.string.review_show_answer),
      style = MonTheme.typography.titleCompact,
      color = colors.surfaceRaised,
    )
  }
}

/** Phone: a 2 × 2 grid. Wide: one row, each button with its key. */
@Composable
private fun Ratings(
  word: ReviewWord,
  enabled: Boolean,
  wide: Boolean,
  onIntent: (ReviewIntent) -> Unit,
) {
  val label = stringResource(Res.string.review_ratings)
  val button: @Composable (ReviewRating, Modifier) -> Unit = { rating, modifier ->
    RatingButton(
      rating = rating,
      interval = word.intervals[rating],
      key = if (wide) rating.value else null,
      enabled = enabled,
      onClick = { onIntent(ReviewIntent.Rate(rating)) },
      modifier = modifier,
    )
  }
  val group = Modifier.fillMaxWidth().semantics { contentDescription = label }
  if (wide) {
    Row(group, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      ReviewRating.entries.forEach { button(it, Modifier.weight(1f)) }
    }
  } else {
    Column(group, verticalArrangement = Arrangement.spacedBy(8.dp)) {
      ReviewRating.entries.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          pair.forEach { button(it, Modifier.weight(1f)) }
        }
      }
    }
  }
}

/**
 * Good is filled: it is the answer for a word that was known. On a phone Again has an icon, so it
 * reads differently from Hard without colour; with keys, the key does that. Disabled while a rating
 * is being saved.
 */
@Composable
private fun RatingButton(
  rating: ReviewRating,
  interval: Long?,
  key: Int?,
  enabled: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MonTheme.colors
  val typography = MonTheme.typography
  val filled = rating == ReviewRating.Good
  // paper60 is used only for disabled controls, which are exempt from the contrast rule.
  val disabled = colors.listItem.subtitle
  val content =
    when {
      !enabled -> disabled
      filled -> colors.surfaceRaised
      else -> colors.textPrimary
    }
  val background =
    when {
      filled && enabled -> colors.secondary
      filled -> colors.vocabEntry.background
      else -> Color.Transparent
    }
  val shape = RoundedCornerShape(percent = 50)
  val interactionSource = remember { MutableInteractionSource() }
  val label = stringResource(rating.label())
  val description =
    interval?.let { stringResource(Res.string.review_rating_description, label, longDuration(it)) }
      ?: label
  Row(
    modifier
      .height(BUTTON_HEIGHT)
      .then(if (enabled) Modifier.stateLayer(interactionSource, shape) else Modifier)
      .clip(shape)
      .background(background)
      .then(
        if (filled) Modifier else Modifier.border(1.dp, if (enabled) content else disabled, shape)
      )
      .clickable(
        enabled = enabled,
        interactionSource = interactionSource,
        indication = null,
        role = Role.Button,
        onClick = onClick,
      )
      .semantics { contentDescription = description }
      .padding(horizontal = 12.dp),
    horizontalArrangement =
      if (key != null) Arrangement.spacedBy(10.dp)
      else Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (key != null) KeyCap(key.toString(), content)
    // With keys shown, the key tells Again from Hard, as in the desktop design.
    if (rating == ReviewRating.Again && key == null) {
      MonIcon(id = Icon.Core.Undo, primaryColor = content, requiredSize = 16.dp)
    }
    Column(
      modifier = Modifier.clearAndSetSemantics {},
      horizontalAlignment =
        if (key != null || rating == ReviewRating.Again) Alignment.Start
        else Alignment.CenterHorizontally,
    ) {
      Text(
        text = label,
        style = typography.labelLarge.copy(fontWeight = FontWeight.Bold, lineHeight = 18.sp),
        color = content,
        maxLines = 1,
        softWrap = false,
      )
      interval?.let {
        Text(
          text = shortDuration(it),
          style = typography.labelSmall.copy(lineHeight = 13.sp),
          color = if (enabled && !filled) colors.inkSoft else content,
        )
      }
    }
  }
}

/** A keyboard key, such as 1 or Space, drawn on a button. */
@Composable
private fun KeyCap(text: String, color: Color) {
  Box(
    Modifier.heightIn(min = 20.dp)
      .widthIn(min = 20.dp)
      .border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
      .clearAndSetSemantics {}
      .padding(horizontal = 5.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(text = text, style = MonTheme.typography.labelSmall, color = color)
  }
}

private fun ReviewRating.label(): StringResource =
  when (this) {
    ReviewRating.Again -> Res.string.review_again
    ReviewRating.Hard -> Res.string.review_hard
    ReviewRating.Good -> Res.string.review_good
    ReviewRating.Easy -> Res.string.review_easy
  }
