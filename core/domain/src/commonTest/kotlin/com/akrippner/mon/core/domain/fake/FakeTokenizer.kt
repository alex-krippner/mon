package com.akrippner.mon.core.domain.fake

import com.akrippner.mon.core.model.data.Language
import com.akrippner.mon.core.model.data.MonToken
import com.akrippner.mon.core.tokenizer.Tokenizer
import com.akrippner.mon.core.tokenizer.TokenizerProvider
import kotlin.time.Duration
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.onStart

class FakeTokenizer(
  private val tokens: List<MonToken> = emptyList(),
  override val language: Language = Language.JAPANESE,
  override val id: String = "fake-tokenizer",
  private val failure: Throwable? = null,
  /** How long [tokenize] takes, in the test's virtual time. */
  private val duration: Duration = Duration.ZERO,
) : Tokenizer {
  val tokenizedTexts = mutableListOf<String>()

  override suspend fun tokenize(text: String): List<MonToken> {
    tokenizedTexts += text
    delay(duration)
    failure?.let { throw it }
    return tokens
  }
}

/**
 * Offers [tokenizer] for its own language only. [tokenizer] can be changed, and [changed] emits, as
 * when a pack is installed or removed.
 */
class FakeTokenizerProvider(
  var tokenizer: Tokenizer? = null,
  private vararg val others: Tokenizer,
) : TokenizerProvider {
  private val trigger = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

  override suspend fun tokenizerFor(language: Language): Tokenizer? =
    (listOfNotNull(tokenizer) + others).firstOrNull { it.language == language }

  // Like the real providers: the current state on collection, then every change.
  override val changes: Flow<Unit> = trigger.onStart { emit(Unit) }

  fun changed() {
    check(trigger.tryEmit(Unit))
  }
}
