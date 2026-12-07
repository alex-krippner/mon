package com.akrippner.mon.feature.account

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.sun.net.httpserver.HttpServer
import java.awt.Desktop
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The desktop's "Sign in with Google": Google's page opens in the browser and redirects to a
 * one-time server on 127.0.0.1 (OAuth for installed apps, with PKCE). The client id and secret of
 * Google's "Desktop app" client come from `MON_GOOGLE_DESKTOP_CLIENT_ID` and
 * `MON_GOOGLE_DESKTOP_CLIENT_SECRET` (or the system properties `mon.googleDesktopClientId` and
 * `mon.googleDesktopClientSecret`). A desktop client's secret is not secret (Google says so), but
 * it is still configuration, not code.
 */
@Composable
actual fun rememberGoogleSignIn(): GoogleSignInLauncher? {
  val config = remember { DesktopGoogleConfig.fromEnvironment() } ?: return null
  return remember(config) { GoogleSignInLauncher { LoopbackGoogleSignIn(config).signIn() } }
}

internal data class DesktopGoogleConfig(val clientId: String, val clientSecret: String) {
  companion object {
    fun fromEnvironment(): DesktopGoogleConfig? {
      val id = setting("mon.googleDesktopClientId", "MON_GOOGLE_DESKTOP_CLIENT_ID")
      val secret = setting("mon.googleDesktopClientSecret", "MON_GOOGLE_DESKTOP_CLIENT_SECRET")
      return if (id != null && secret != null) DesktopGoogleConfig(id, secret) else null
    }

    private fun setting(property: String, env: String): String? =
      (System.getProperty(property) ?: System.getenv(env))?.takeIf { it.isNotBlank() }
  }
}

internal class LoopbackGoogleSignIn(private val config: DesktopGoogleConfig) {
  private val random = SecureRandom()

  suspend fun signIn(): GoogleSignInResult =
    withContext(Dispatchers.IO) {
      if (!Desktop.isDesktopSupported()) return@withContext GoogleSignInResult.Failed
      val verifier = randomToken(48)
      val state = randomToken(24)
      val nonce = randomToken(24)
      val code = CompletableDeferred<String?>()
      val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
      server.createContext("/") { exchange ->
        val query = parseQuery(exchange.requestURI.rawQuery.orEmpty())
        // Only Google's redirect carries our state. Any other request to this port (a browser
        // asking for a favicon, a page on the web trying its luck) gets a 400 and is ignored, so it
        // can't cancel the sign-in.
        val ours = query["state"] == state
        val answer = if (ours) "Mon: you can close this window." else "Not found."
        if (ours) code.complete(query["code"]) // No code: the user said no at Google.
        val page = answer.encodeToByteArray()
        exchange.responseHeaders.add("Content-Type", "text/plain; charset=utf-8")
        exchange.sendResponseHeaders(if (ours) 200 else 400, page.size.toLong())
        exchange.responseBody.use { it.write(page) }
      }
      server.start()
      try {
        val redirect = "http://127.0.0.1:${server.address.port}"
        val url =
          "https://accounts.google.com/o/oauth2/v2/auth?" +
            form(
              "client_id" to config.clientId,
              "redirect_uri" to redirect,
              "response_type" to "code",
              "scope" to "openid email",
              "code_challenge" to challenge(verifier),
              "code_challenge_method" to "S256",
              "state" to state,
              "nonce" to nonce,
            )
        Desktop.getDesktop().browse(URI(url))
        val received =
          withTimeoutOrNull(5.minutes) { code.await() }
            ?: return@withContext GoogleSignInResult.Cancelled
        exchange(received, verifier, redirect, nonce)
      } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        GoogleSignInResult.Failed
      } finally {
        server.stop(0)
      }
    }

  private fun exchange(
    code: String,
    verifier: String,
    redirect: String,
    nonce: String,
  ): GoogleSignInResult {
    val body =
      form(
        "code" to code,
        "client_id" to config.clientId,
        "client_secret" to config.clientSecret,
        "redirect_uri" to redirect,
        "grant_type" to "authorization_code",
        "code_verifier" to verifier,
      )
    val response =
      HttpClient.newHttpClient()
        .send(
          HttpRequest.newBuilder(URI("https://oauth2.googleapis.com/token"))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build(),
          HttpResponse.BodyHandlers.ofString(),
        )
    if (response.statusCode() != 200) return GoogleSignInResult.Failed
    val idToken =
      Json.parseToJsonElement(response.body()).jsonObject["id_token"]?.jsonPrimitive?.content
    // The token must be the one this sign-in asked for, not one Google issued for another request.
    return if (idToken != null && idTokenNonce(idToken) == nonce) GoogleSignInResult.Token(idToken)
    else GoogleSignInResult.Failed
  }

  private fun randomToken(bytes: Int): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(bytes).also(random::nextBytes))

  private fun challenge(verifier: String): String =
    Base64.getUrlEncoder()
      .withoutPadding()
      .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.encodeToByteArray()))

  private fun form(vararg pairs: Pair<String, String>): String =
    pairs.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, Charsets.UTF_8)}" }

  private fun parseQuery(query: String): Map<String, String> =
    query
      .split('&')
      .filter { '=' in it }
      .associate {
        val (k, v) = it.split('=', limit = 2)
        URLDecoder.decode(k, Charsets.UTF_8) to URLDecoder.decode(v, Charsets.UTF_8)
      }
}

/** The `nonce` claim of an ID token. Only for comparing: the server checks the signature. */
internal fun idTokenNonce(idToken: String): String? =
  try {
    val payload = Base64.getUrlDecoder().decode(idToken.split('.')[1]).decodeToString()
    Json.parseToJsonElement(payload).jsonObject["nonce"]?.jsonPrimitive?.content
  } catch (e: Exception) {
    null
  }
