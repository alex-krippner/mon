package com.akrippner.mon.core.tokenizer

import com.akrippner.mon.core.model.data.Language
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * An installed pack first, Mon's server otherwise. The local tokenizer works offline and keeps the
 * user's text on the device; the server covers languages without a pack (German) and devices
 * without one.
 *
 * If the language has no pack and the server can't be reached, [tokenizerFor] throws
 * [TokenizerUnavailableException] and the reading stays pending.
 */
internal class CompositeTokenizerProvider(
  private val local: TokenizerProvider,
  private val remote: TokenizerProvider,
) : TokenizerProvider {
  override suspend fun tokenizerFor(language: Language): Tokenizer? =
    local.tokenizerFor(language) ?: remote.tokenizerFor(language)

  /** Both emit on collection, so this emits once then, and again when either changes. */
  override val changes: Flow<Unit> = combine(local.changes, remote.changes) { _, _ -> }
}
