package com.akrippner.mon.core.network

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class MonApiTest {
  private val json = headersOf(HttpHeaders.ContentType, "application/json")

  private fun api(handler: MockRequestHandler) =
    createMonApi(MockEngine(handler), "https://api.example.test/")

  @Test
  fun tokenizePostsCamelCaseAndDecodesTokens() = runTest {
    var sent = ""
    val api = api { request ->
      assertEquals("https://api.example.test/v1/tokenize", request.url.toString())
      sent = request.body.toByteArray().decodeToString()
      respond(
        """{"tokenizerId":"t@1","tokens":[
          {"surface":"猫","dictionaryForm":"猫","pronunciation":"ネコ","partOfSpeech":["名詞"]},
          {"surface":" ","dictionaryForm":" ","pronunciation":null,"partOfSpeech":["SPACE"],
           "aFieldFromTheFuture":1}]}""",
        headers = json,
      )
    }

    val response = api.tokenize("ja", "猫 ")

    assertEquals("""{"language":"ja","text":"猫 "}""", sent)
    assertEquals("t@1", response.tokenizerId)
    assertEquals("ネコ", response.tokens[0].pronunciation)
    assertNull(response.tokens[1].pronunciation)
    assertEquals(listOf("名詞"), response.tokens[0].partOfSpeech)
  }

  @Test
  fun listsTokenizers() = runTest {
    val api = api {
      respond("""{"tokenizers":[{"language":"de","id":"spacy@3"}]}""", headers = json)
    }

    assertEquals(listOf("de" to "spacy@3"), api.tokenizers().map { it.language to it.id })
  }

  @Test
  fun overloadedOrStartingServerIsUnavailable() = runTest {
    for (status in listOf(429, 500, 502, 503, 408)) {
      val api = api { respondError(HttpStatusCode.fromValue(status)) }
      assertFailsWith<ApiUnavailableException>("status $status") { api.tokenizers() }
    }
  }

  @Test
  fun connectionFailureIsUnavailable() = runTest {
    val api = api { throw IOException("offline") }

    assertFailsWith<ApiUnavailableException> { api.tokenize("ja", "x") }
  }

  @Test
  fun clientErrorIsARequestError() = runTest {
    val api = api { respondError(HttpStatusCode.BadRequest) }

    val error = assertFailsWith<ApiRequestException> { api.tokenize("fr", "x") }
    assertEquals(400, error.status)
  }

  @Test
  fun tokenizerFailureOnTheTextIsARequestErrorNotUnavailable() = runTest {
    val api = api {
      respond(
        """{"type":"tokenizer-failed","title":"Tokenizer failed","status":500}""",
        HttpStatusCode.InternalServerError,
        headersOf(HttpHeaders.ContentType, "application/problem+json"),
      )
    }

    val error = assertFailsWith<ApiRequestException> { api.tokenize("ja", "x") }
    assertEquals("tokenizer-failed", error.type)
  }

  @Test
  fun answerThatBreaksTheContractIsARequestError() = runTest {
    val api = api { respond("""{"unexpected":true}""", headers = json) }

    assertFailsWith<ApiRequestException> { api.tokenizers() }
  }

  @Test
  fun readyIsTrueOnlyFor200AndNeverThrows() = runTest {
    assertTrue(api { respond("""{"status":"ready"}""") }.ready())
    assertFalse(api { respondError(HttpStatusCode.ServiceUnavailable) }.ready())
    assertFalse(api { throw IOException("offline") }.ready())
  }

  @Test
  fun textLimitMatchesTheContract() {
    val contract = File(System.getProperty("mon.contract.dir"), "openapi.json").readText()
    val maxLength =
      Json.parseToJsonElement(contract)
        .jsonObject["components"]!!
        .jsonObject["schemas"]!!
        .jsonObject["TokenizeRequest"]!!
        .jsonObject["properties"]!!
        .jsonObject["text"]!!
        .jsonObject["maxLength"]!!
        .jsonPrimitive
        .int

    assertEquals(maxLength, MonApi.MAX_TEXT_CHARS)
  }
}
