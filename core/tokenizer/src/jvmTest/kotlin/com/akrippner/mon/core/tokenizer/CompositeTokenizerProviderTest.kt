package com.akrippner.mon.core.tokenizer

import com.akrippner.mon.core.model.data.Language
import com.akrippner.mon.core.model.data.MonToken
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private class NamedTokenizer(override val language: Language, override val id: String) : Tokenizer {
  override suspend fun tokenize(text: String) = listOf(MonToken(text, text, "", listOf("X")))
}

private class StubProvider(vararg tokenizers: Tokenizer, val unavailable: Boolean = false) :
  TokenizerProvider {
  var tokenizers = tokenizers.toList()
  private val version = MutableStateFlow(0)

  override suspend fun tokenizerFor(language: Language): Tokenizer? {
    if (unavailable) throw TokenizerUnavailableException("down")
    return tokenizers.firstOrNull { it.language == language }
  }

  override val changes: Flow<Unit> = version.map {}

  fun changed() {
    version.value++
  }
}

class CompositeTokenizerProviderTest {
  @Test
  fun prefersTheLocalPack() = runTest {
    val composite =
      CompositeTokenizerProvider(
        StubProvider(NamedTokenizer(Language.JAPANESE, "local")),
        StubProvider(NamedTokenizer(Language.JAPANESE, "remote")),
      )

    assertEquals("local", composite.tokenizerFor(Language.JAPANESE)?.id)
  }

  @Test
  fun fallsBackToTheServer() = runTest {
    val composite =
      CompositeTokenizerProvider(
        StubProvider(NamedTokenizer(Language.JAPANESE, "local")),
        StubProvider(NamedTokenizer(Language.GERMAN, "remote")),
      )

    assertEquals("remote", composite.tokenizerFor(Language.GERMAN)?.id)
    assertNull(composite.tokenizerFor(Language.ENGLISH))
  }

  @Test
  fun localPackWorksWhileTheServerIsDown() = runTest {
    val composite =
      CompositeTokenizerProvider(
        StubProvider(NamedTokenizer(Language.JAPANESE, "local")),
        StubProvider(unavailable = true),
      )

    assertEquals("local", composite.tokenizerFor(Language.JAPANESE)?.id)
    assertFailsWith<TokenizerUnavailableException> { composite.tokenizerFor(Language.GERMAN) }
  }

  @Test
  fun changesEmitOnceAtStartAndOnEitherChange() = runTest {
    val local = StubProvider()
    val remote = StubProvider()
    val composite = CompositeTokenizerProvider(local, remote)
    val emissions = mutableListOf<Unit>()
    backgroundScope.launch { composite.changes.toList(emissions) }
    runCurrent()
    assertEquals(1, emissions.size)

    local.changed()
    runCurrent()
    remote.changed()
    runCurrent()

    assertEquals(3, emissions.size)
  }
}
