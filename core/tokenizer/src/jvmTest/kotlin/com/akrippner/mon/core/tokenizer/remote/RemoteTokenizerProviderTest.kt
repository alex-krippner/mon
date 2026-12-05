package com.akrippner.mon.core.tokenizer.remote

import com.akrippner.mon.core.model.data.Language
import com.akrippner.mon.core.network.MonApi
import com.akrippner.mon.core.network.createMonApi
import com.akrippner.mon.core.tokenizer.TokenizerUnavailableException
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A scripted server: tokenizers, a reachability switch, and tokens that echo the text by line. */
private class FakeServer {
  var up = true
  var tokenizerIds = mapOf("ja" to "sudachipy-core@1", "de" to "spacy-de@1", "xx" to "unknown@1")
  val texts = mutableListOf<String>()
  /** When set, /v1/tokenize answers with this status. */
  var tokenizeStatus: HttpStatusCode? = null
  /** The `type` of the problem that goes with [tokenizeStatus], if any. */
  var tokenizeProblemType: String? = null
  var tokenizersCalls = 0

  private val json = headersOf(HttpHeaders.ContentType, "application/json")

  /** [dispatcher]: the test's, so the server answers in virtual time. */
  fun api(dispatcher: CoroutineDispatcher): MonApi =
    createMonApi(
      MockEngine(
        MockEngineConfig().apply {
          this.dispatcher = dispatcher
          addHandler { request -> answer(request) }
        }
      ),
      "https://api.example.test",
    )

  private suspend fun MockRequestHandleScope.answer(request: HttpRequestData): HttpResponseData {
    if (!up) throw IOException("offline")
    return when (request.url.encodedPath) {
      "/ready" -> respond("""{"status":"ready"}""")
      "/v1/tokenizers" -> {
        tokenizersCalls++
        val list =
          tokenizerIds.entries.joinToString(",") { (language, id) ->
            """{"language":"$language","id":"$id"}"""
          }
        respond("""{"tokenizers":[$list]}""", headers = json)
      }
      "/v1/tokenize" -> {
        tokenizeStatus?.let { status ->
          val problem = tokenizeProblemType
          return if (problem == null) respondError(status)
          else
            respondError(
              status,
              content = """{"type":"$problem","title":"x","status":${status.value}}""",
              headers = headersOf(HttpHeaders.ContentType, "application/problem+json"),
            )
        }
        val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString())
        val language = body.jsonObject["language"]!!.jsonPrimitive.content
        val text = body.jsonObject["text"]!!.jsonPrimitive.content
        texts += text
        val id = tokenizerIds.getValue(language)
        // One token per line and one per line break, so the surfaces cover the text.
        val lines = text.split("\n")
        val parts =
          lines.flatMapIndexed { i, line ->
            listOfNotNull(line.takeIf { it.isNotEmpty() }, "\n".takeIf { i < lines.size - 1 })
          }
        val list =
          parts.joinToString(",") {
            val surface = Json.encodeToString(String.serializer(), it)
            """{"surface":$surface,"dictionaryForm":$surface,"pronunciation":null,"partOfSpeech":["X"]}"""
          }
        respond("""{"tokenizerId":"$id","tokens":[$list]}""", headers = json)
      }
      else -> respondError(HttpStatusCode.NotFound)
    }
  }
}

private fun String.Companion.serializer() = kotlinx.serialization.serializer<String>()

class RemoteTokenizerProviderTest {
  private val server = FakeServer()

  private fun TestScope.provider() =
    RemoteTokenizerProvider(
      server.api(StandardTestDispatcher(testScheduler)),
      backgroundScope,
      firstRetry = 30.seconds,
      maxRetry = 2.minutes,
    )

  @Test
  fun offersTheServersTokenizersForKnownLanguages() = runTest {
    val provider = provider()

    assertEquals("sudachipy-core@1", provider.tokenizerFor(Language.JAPANESE)?.id)
    assertEquals("spacy-de@1", provider.tokenizerFor(Language.GERMAN)?.id)
    assertNull(provider.tokenizerFor(Language.ENGLISH))
    assertEquals(1, server.tokenizersCalls) // Asked once, then kept.
  }

  @Test
  fun tokenizesAndMapsANullReadingToBlank() = runTest {
    val tokenizer = provider().tokenizerFor(Language.GERMAN)!!

    val tokens = tokenizer.tokenize("Haus")

    assertEquals("Haus", tokens.single().surface)
    assertEquals("", tokens.single().pronunciation)
  }

  @Test
  fun longTextIsSplitAtLineBreaksAndJoined() = runTest {
    val tokenizer = provider().tokenizerFor(Language.JAPANESE)!!
    val line = "あ".repeat(30_000) + "\n"
    val text = line + line + "い"

    val tokens = tokenizer.tokenize(text)

    assertEquals(text, tokens.joinToString("") { it.surface })
    assertEquals(listOf(line, line + "い"), server.texts)
    assert(server.texts.all { it.length <= MonApi.MAX_TEXT_CHARS })
  }

  @Test
  fun unreachableServerIsUnavailableAndChangesEmitOnceItIsBack() = runTest {
    server.up = false
    val provider = provider()
    val emissions = mutableListOf<Unit>()
    backgroundScope.launch { provider.changes.toList(emissions) }
    runCurrent()
    assertEquals(1, emissions.size) // Once on collection.

    assertFailsWith<TokenizerUnavailableException> { provider.tokenizerFor(Language.GERMAN) }

    advanceTimeBy(31.seconds)
    assertEquals(1, emissions.size) // Still down: no change.

    server.up = true
    advanceTimeBy(61.seconds) // The second check waits twice as long.
    assertEquals(2, emissions.size)
    assertEquals("spacy-de@1", provider.tokenizerFor(Language.GERMAN)?.id)
  }

  @Test
  fun failingTokenizeIsUnavailableAndForgetsTheList() = runTest {
    val provider = provider()
    val tokenizer = provider.tokenizerFor(Language.GERMAN)!!
    server.up = false

    assertFailsWith<TokenizerUnavailableException> { tokenizer.tokenize("Haus") }

    server.up = true
    advanceTimeBy(31.seconds) // The probe sees the server again.
    provider.tokenizerFor(Language.GERMAN)
    assertEquals(2, server.tokenizersCalls)
  }

  @Test
  fun whileTheServerIsDownCallsFailAtOnceWithoutTheNetwork() = runTest {
    server.up = false
    val provider = provider()
    assertFailsWith<TokenizerUnavailableException> { provider.tokenizerFor(Language.GERMAN) }
    val calls = server.tokenizersCalls

    assertFailsWith<TokenizerUnavailableException> { provider.tokenizerFor(Language.ENGLISH) }

    assertEquals(calls, server.tokenizersCalls)
  }

  @Test
  fun refusedTextFailsAloneAndAnnouncesNothing() = runTest {
    val provider = provider()
    val emissions = mutableListOf<Unit>()
    backgroundScope.launch { provider.changes.toList(emissions) }
    val tokenizer = provider.tokenizerFor(Language.GERMAN)!!

    for (status in listOf(HttpStatusCode.NotFound, HttpStatusCode.UnprocessableEntity)) {
      server.tokenizeStatus = status
      // Not "unavailable": that would block the language. And no change: that would retry at once.
      assertFailsWith<IllegalStateException> { tokenizer.tokenize("Haus") }
    }
    runCurrent()

    assertEquals(1, emissions.size)
  }

  @Test
  fun droppedLanguageIsAnnouncedOnce() = runTest {
    val provider = provider()
    val emissions = mutableListOf<Unit>()
    backgroundScope.launch { provider.changes.toList(emissions) }
    val tokenizer = provider.tokenizerFor(Language.GERMAN)!!
    server.tokenizeStatus = HttpStatusCode.BadRequest
    server.tokenizeProblemType = "unsupported-language"
    server.tokenizerIds = server.tokenizerIds - "de"

    assertFailsWith<TokenizerUnavailableException> { tokenizer.tokenize("Haus") }
    runCurrent()

    assertEquals(2, emissions.size)
    assertNull(provider.tokenizerFor(Language.GERMAN))
  }

  @Test
  fun answerFromAnotherTokenizerIsRejectedAndAnnounced() = runTest {
    val provider = provider()
    val emissions = mutableListOf<Unit>()
    backgroundScope.launch { provider.changes.toList(emissions) }
    val tokenizer = provider.tokenizerFor(Language.JAPANESE)!!
    server.tokenizerIds = server.tokenizerIds + ("ja" to "sudachipy-core@2")

    // The tokens would be stored under the old id, so they are not used.
    assertFailsWith<TokenizerUnavailableException> { tokenizer.tokenize("猫") }
    runCurrent()

    assertEquals(2, emissions.size)
    assertEquals("sudachipy-core@2", provider.tokenizerFor(Language.JAPANESE)?.id)
  }

  @Test
  fun aBadRequestThatIsNotAnUnsupportedLanguageFailsAloneAndAnnouncesNothing() = runTest {
    val provider = provider()
    val emissions = mutableListOf<Unit>()
    backgroundScope.launch { provider.changes.toList(emissions) }
    val tokenizer = provider.tokenizerFor(Language.GERMAN)!!

    // A proxy, or another layer: nothing says the language is gone, so the list is kept.
    server.tokenizeStatus = HttpStatusCode.BadRequest
    assertFailsWith<IllegalStateException> { tokenizer.tokenize("Haus") }
    server.tokenizeProblemType = "http-error"
    assertFailsWith<IllegalStateException> { tokenizer.tokenize("Haus") }
    runCurrent()

    assertEquals(1, emissions.size)
    assertEquals(1, server.tokenizersCalls)
  }

  @Test
  fun aCollectorThatReactsAtOnceFindsTheServerBack() = runTest {
    server.up = false
    val provider = provider()
    val seen = mutableListOf<Result<String?>>()
    // Unconfined: the collector runs inside the probe's own `changes` update, the tightest race.
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      provider.changes.collect {
        seen += runCatching { provider.tokenizerFor(Language.GERMAN)?.id }
      }
    }
    runCurrent()
    assertEquals(1, seen.size)
    assertTrue(seen.single().isFailure) // Down: the first emission finds nothing.

    server.up = true
    advanceTimeBy(31.seconds)
    runCurrent()

    assertEquals(2, seen.size)
    assertEquals("spacy-de@1", seen.last().getOrNull())
  }

  @Test
  fun aServerThatKeepsChangingItsTokenizerIsAnnouncedOncePerCooldown() = runTest {
    val provider = provider()
    val emissions = mutableListOf<Unit>()
    backgroundScope.launch { provider.changes.toList(emissions) }
    val tokenizer = provider.tokenizerFor(Language.JAPANESE)!!
    server.tokenizerIds = server.tokenizerIds + ("ja" to "sudachipy-core@2")

    // Two machines of a rolling deploy disagree: every answer carries another id than the list.
    repeat(3) { assertFailsWith<TokenizerUnavailableException> { tokenizer.tokenize("猫") } }
    runCurrent()

    assertEquals(2, emissions.size) // On collection, and the first change at once.

    advanceTimeBy(31.seconds)

    assertEquals(3, emissions.size) // The others, as one.
    advanceTimeBy(31.seconds)
    assertEquals(3, emissions.size) // Nothing more is waiting.
  }

  @Test
  fun splitTextNeverBreaksASurrogatePair() {
    val text = "a" + "😀".repeat(5)

    val pieces = splitText(text, 4)

    assertEquals(text, pieces.joinToString(""))
    assert(pieces.all { it.length <= 4 && !it.last().isHighSurrogate() })
  }
}
