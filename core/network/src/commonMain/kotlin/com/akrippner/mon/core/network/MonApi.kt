package com.akrippner.mon.core.network

import com.akrippner.mon.core.network.api.model.AccountDto
import com.akrippner.mon.core.network.api.model.DevSignInRequest
import com.akrippner.mon.core.network.api.model.GoogleSignInRequest
import com.akrippner.mon.core.network.api.model.RefreshRequest
import com.akrippner.mon.core.network.api.model.SessionResponse
import com.akrippner.mon.core.network.api.model.SyncRequest
import com.akrippner.mon.core.network.api.model.SyncResponse
import com.akrippner.mon.core.network.api.model.TokenizeRequest
import com.akrippner.mon.core.network.api.model.TokenizeResponse
import com.akrippner.mon.core.network.api.model.TokenizerDto
import com.akrippner.mon.core.network.api.model.TokenizersResponse
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.timeout
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The base URL of Mon's server: `https://api.<domain>`, a name we own, so moving the server to
 * another host is a DNS change, not an app release (ADR 7). Never a name the host assigns: a
 * shipped client would send its users' texts to whoever holds that name next.
 *
 * Null until the domain exists: the app then uses installed packs only. For development, the system
 * property `mon.apiUrl` sets it (the Android debug build does, from `-Pmon.apiUrl`), and so does
 * the environment variable `MON_API_URL` on desktop.
 */
val MON_API_URL: String? = null

/**
 * Mon's server, as the published contract (`contract/openapi.json`) describes it. The models are
 * generated from that file; this class adds the calls and maps failures to two exceptions:
 * [ApiUnavailableException] (try again later) and [ApiRequestException] (this request will not
 * succeed as it is).
 */
class MonApi internal constructor(private val client: HttpClient, baseUrl: String) {
  private val base = baseUrl.trimEnd('/')

  /**
   * The tokens of [text]. The server accepts at most [MAX_TEXT_CHARS] characters; the caller splits
   * longer texts.
   */
  suspend fun tokenize(language: String, text: String): TokenizeResponse =
    call {
        client.post("$base/v1/tokenize") {
          contentType(ContentType.Application.Json)
          setBody(TokenizeRequest(language = language, text = text))
        }
      }
      .decode()

  /** The languages the server can tokenize, with the tokenizer id each answer will carry. */
  suspend fun tokenizers(): List<TokenizerDto> =
    call { client.get("$base/v1/tokenizers") }.decode<TokenizersResponse>().tokenizers

  /** Signs in with a Google ID token (ADR 9) and returns the server's own tokens. */
  suspend fun signInWithGoogle(idToken: String): SessionResponse =
    call {
        client.post("$base/v1/auth/google") {
          contentType(ContentType.Application.Json)
          setBody(GoogleSignInRequest(idToken = idToken))
        }
      }
      .decode()

  /**
   * Signs in a named account without Google. Only a server started for local development takes it
   * (ADR 9): any other answers 404.
   */
  suspend fun signInForDevelopment(name: String): SessionResponse =
    call {
        client.post("$base/v1/auth/dev") {
          contentType(ContentType.Application.Json)
          setBody(DevSignInRequest(name = name))
        }
      }
      .decode()

  /**
   * New tokens for [refreshToken], which is used up. A 401 [ApiRequestException] means the session
   * is over: sign in again.
   */
  suspend fun refresh(refreshToken: String): SessionResponse =
    call {
        client.post("$base/v1/auth/refresh") {
          contentType(ContentType.Application.Json)
          setBody(RefreshRequest(refreshToken = refreshToken))
        }
      }
      .decode()

  /** Ends the session of [refreshToken] on the server. */
  suspend fun signOut(refreshToken: String) {
    call {
      client.post("$base/v1/auth/sign-out") {
        contentType(ContentType.Application.Json)
        setBody(RefreshRequest(refreshToken = refreshToken))
      }
    }
  }

  suspend fun account(accessToken: String): AccountDto =
    call { client.get("$base/v1/account") { bearerAuth(accessToken) } }.decode()

  /** Deletes the account and everything synced to it. */
  suspend fun deleteAccount(accessToken: String) {
    call { client.delete("$base/v1/account") { bearerAuth(accessToken) } }
  }

  /** Pushes local changes and pulls the next page of the account's changes (ADR 10). */
  suspend fun sync(accessToken: String, request: SyncRequest): SyncResponse =
    call {
        client.post("$base/v1/sync") {
          bearerAuth(accessToken)
          contentType(ContentType.Application.Json)
          // A reading can be several MB; the default 60 s would fail it for good on a slow link.
          timeout {
            requestTimeoutMillis = SYNC_REQUEST_TIMEOUT_MS
            socketTimeoutMillis = SYNC_REQUEST_TIMEOUT_MS
          }
          setBody(request)
        }
      }
      .decode()

  /** Whether the server answers and has loaded its tokenizers. Never throws, except to cancel. */
  suspend fun ready(): Boolean =
    try {
      client.get("$base/ready").status == HttpStatusCode.OK
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      false
    }

  private suspend fun call(request: suspend () -> HttpResponse): HttpResponse {
    val response =
      try {
        request()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        // Offline, DNS, TLS, timeouts: nothing the request could change.
        throw ApiUnavailableException("Mon's server can't be reached", e)
      }
    val status = response.status
    if (status.isSuccess()) return response
    val type = response.problemType()
    return when {
      // The server tried and its tokenizer failed on this text: retrying won't help this text.
      type in PERMANENT_PROBLEMS ->
        throw ApiRequestException(status.value, "Mon's server failed on this text", type = type)
      status.value in RETRYABLE || status.value >= 500 ->
        throw ApiUnavailableException("Mon's server answered ${status.value}; try again later")
      else ->
        throw ApiRequestException(status.value, "Mon's server refused the request", type = type)
    }
  }

  /** The `type` of an application/problem+json answer, or null. */
  private suspend fun HttpResponse.problemType(): String? =
    try {
      Json.parseToJsonElement(bodyAsText()).jsonObject["type"]?.jsonPrimitive?.contentOrNull
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      null
    }

  private suspend inline fun <reified T> HttpResponse.decode(): T =
    try {
      body()
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      throw ApiRequestException(status.value, "Unexpected answer from Mon's server", e)
    }

  companion object {
    /** `maxLength` of `TokenizeRequest.text` in the contract; a test checks they agree. */
    const val MAX_TEXT_CHARS = 50_000

    // Timeout, rate limit; 5xx includes 503 (starting or at capacity).
    private const val SYNC_REQUEST_TIMEOUT_MS = 300_000L
    private val RETRYABLE = setOf(408, 429)
    private val PERMANENT_PROBLEMS = setOf("tokenizer-failed")
  }
}

/** Builds the API on [engine], e.g. OkHttp in the app or a MockEngine in tests. */
fun createMonApi(engine: HttpClientEngine, baseUrl: String): MonApi =
  MonApi(
    HttpClient(engine) {
      expectSuccess = false
      install(ContentNegotiation) {
        // Responses may gain fields (ADR 4); an older app ignores them.
        json(Json { ignoreUnknownKeys = true })
      }
      install(HttpTimeout) {
        connectTimeoutMillis = 10_000
        socketTimeoutMillis = 30_000
        requestTimeoutMillis = 60_000
      }
    },
    baseUrl,
  )

/** The server can't answer right now (offline, overloaded, starting). Try again later. */
class ApiUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The server refused this request, or answered something the contract does not allow. */
class ApiRequestException(
  val status: Int,
  message: String,
  cause: Throwable? = null,
  /** The problem `type`, e.g. "unsupported-language", if the server sent one. */
  val type: String? = null,
) : Exception("$message ($status${type?.let { ", $it" } ?: ""})", cause) {
  /** The access token is missing, expired or revoked, or the refresh token is no longer valid. */
  val isUnauthorized: Boolean
    get() = status == 401
}
