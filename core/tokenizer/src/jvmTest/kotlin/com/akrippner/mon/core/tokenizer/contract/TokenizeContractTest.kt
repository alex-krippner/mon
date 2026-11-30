package com.akrippner.mon.core.tokenizer.contract

import com.akrippner.mon.core.model.data.Language
import com.akrippner.mon.core.network.createMonApi
import com.akrippner.mon.core.tokenizer.remote.RemoteTokenizerProvider
import com.akrippner.mon.core.tokenizer.sudachi.SudachiReader
import com.akrippner.mon.core.tokenizer.sudachi.sudachiPack
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assume.assumeTrue

/**
 * The server's token fixtures (contract/fixtures/tokenize, written by
 * server/scripts/make_fixtures.py) seen from the app: they decode through the real client, and for
 * Japanese, the app's own Sudachi gives the same tokens as the server's SudachiPy.
 */
class TokenizeContractTest {
  private val fixtures: List<Pair<String, JsonObject>> =
    File(System.getProperty("mon.contract.dir"), "fixtures/tokenize")
      .listFiles { file -> file.extension == "json" }!!
      .sortedBy { it.name }
      .map { it.nameWithoutExtension to Json.parseToJsonElement(it.readText()).jsonObject }

  private fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.content

  @Test
  fun everyFixtureDecodesThroughTheRemoteTokenizer() = runTest {
    assertTrue(fixtures.isNotEmpty())
    for ((name, fixture) in fixtures) {
      val answer = buildJsonObject {
        put("tokenizerId", fixture.getValue("tokenizerId"))
        put("tokens", fixture.getValue("tokens"))
      }
      val language = fixture.string("language")
      val api =
        createMonApi(
          MockEngine { request ->
            val body =
              if (request.url.encodedPath == "/v1/tokenizers")
                """{"tokenizers":[{"language":"$language","id":"${fixture.string("tokenizerId")}"}]}"""
              else answer.toString()
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
          },
          "https://api.example.test",
        )
      val tokenizer =
        RemoteTokenizerProvider(api, backgroundScope).tokenizerFor(Language.fromTag(language))!!

      val tokens = tokenizer.tokenize(fixture.string("text"))

      assertEquals(fixture.string("text"), tokens.joinToString("") { it.surface }, name)
      assertEquals(fixture.getValue("tokens").jsonArray.size, tokens.size, name)
    }
  }

  /**
   * The Java ↔ Python check (ADR 3): runs when the sudachi-core pack is on this machine, installed
   * by the app or fetched for the server (server/scripts/fetch_packs.py); skipped otherwise.
   */
  @Test
  fun appSudachiGivesTheServersTokens() = runTest {
    val dictionary =
      listOf(
          File(System.getProperty("user.home"), ".mon/dictionaries/sudachi-core/pack.dat"),
          File(System.getProperty("mon.contract.dir"), "../server/data/sudachi-core/pack.dat"),
        )
        .firstOrNull { it.isFile }
    assumeTrue("No sudachi-core pack on this machine", dictionary != null)
    val reader = SudachiReader(dictionary!!, sudachiPack())

    val differences = mutableListOf<String>()
    for ((name, fixture) in fixtures.filter { it.second.string("language") == "ja" }) {
      val expected =
        fixture.getValue("tokens").jsonArray.map { token ->
          val t = token.jsonObject
          listOf(
            t.string("surface"),
            t.string("dictionaryForm"),
            reading(t["pronunciation"]?.jsonPrimitive?.content ?: ""),
            t.getValue("partOfSpeech").jsonArray.joinToString(",") { it.jsonPrimitive.content },
          )
        }

      val actual =
        reader.tokenize(fixture.string("text")).map {
          listOf(
            it.surface,
            it.dictionaryForm,
            reading(it.pronunciation),
            it.partOfSpeech.joinToString(","),
          )
        }

      if (expected.size != actual.size) {
        differences += "$name: ${expected.size} tokens on the server, ${actual.size} in the app"
      }
      expected.zip(actual).forEachIndexed { i, (server, app) ->
        if (server != app) differences += "$name #$i: server $server, app $app"
      }
    }
    reader.close()
    assertEquals(emptyList(), differences, "The app's Sudachi and the server disagree")
  }

  /**
   * The one known difference between the engines: for a number joined across a separator ("3,000"),
   * Java Sudachi 0.7.5 keeps the separator in the reading (サン,レイレイレイ) and SudachiPy 0.6 drops it
   * (サンレイレイレイ). Surfaces, dictionary forms and parts of speech agree, and those are what saved
   * words are keyed on. Any other difference fails this test.
   */
  private fun reading(text: String) = text.replace(",", "")
}
