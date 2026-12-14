package com.akrippner.mon.core.account

import com.akrippner.mon.core.network.ApiRequestException
import com.akrippner.mon.core.network.createMonApi
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

class AccountManagerTest {
  private class MemoryStore : SessionStore {
    var session: StoredSession? = null

    override suspend fun load() = session

    override suspend fun save(session: StoredSession) {
      this.session = session
    }

    override suspend fun clear() {
      session = null
    }
  }

  private var clock = 1_000_000L
  private var refreshes = 0
  private var refreshAnswer = HttpStatusCode.OK
  private val calls = mutableListOf<String>()

  private fun session(n: Int) =
    """{"account":{"id":"acc","email":null},"accessToken":"access-$n",""" +
      """"accessTokenExpiresIn":900,"refreshToken":"refresh-$n"}"""

  private val engine = MockEngine { request ->
    val body = (request.body as? OutgoingContent.ByteArrayContent)?.bytes()?.decodeToString()
    calls += "${request.url.encodedPath} ${request.headers[HttpHeaders.Authorization] ?: body}"
    val json = headersOf(HttpHeaders.ContentType, "application/json")
    when (request.url.encodedPath) {
      "/v1/auth/google" -> respond(session(0), HttpStatusCode.OK, json)
      "/v1/auth/refresh" ->
        if (refreshAnswer == HttpStatusCode.OK) respond(session(++refreshes), refreshAnswer, json)
        else respond("""{"type":"invalid-token"}""", refreshAnswer, json)
      "/v1/account" ->
        if (request.headers[HttpHeaders.Authorization] == "Bearer access-0")
          respond("", HttpStatusCode.Unauthorized)
        else respond("""{"id":"acc","email":null}""", HttpStatusCode.OK, json)
      else -> respond("", HttpStatusCode.NoContent)
    }
  }
  private val store = MemoryStore()
  private val manager =
    AccountManager(createMonApi(engine, "https://mon.test"), store, now = { clock })

  @Test
  fun signingInStoresTheSession() = runTest {
    assertEquals("acc", manager.signInWithGoogle("google"))

    assertEquals(AccountState.SignedIn("acc", null), manager.state.value)
    assertEquals("refresh-0", store.session?.refreshToken)
  }

  @Test
  fun anExpiredAccessTokenIsRefreshedBeforeUse() = runTest {
    manager.signInWithGoogle("google")
    clock += 900_000

    val token = manager.authorized { it }

    assertEquals("access-1", token)
    assertEquals("refresh-1", store.session?.refreshToken)
  }

  @Test
  fun aRefusedAccessTokenIsRefreshedOnce_andTheCallRepeated() = runTest {
    manager.signInWithGoogle("google")

    val api = createMonApi(engine, "https://mon.test")
    val account = manager.authorized { api.account(it) }

    assertEquals("acc", account.id)
    assertEquals(1, refreshes)
  }

  @Test
  fun aRefusedRefreshEndsTheSession() = runTest {
    manager.signInWithGoogle("google")
    clock += 900_000
    refreshAnswer = HttpStatusCode.Unauthorized

    val failure = assertFailsWith<AccountException> { manager.authorized { it } }

    assertEquals(AccountFailure.SessionExpired, failure.failure)
    assertEquals(AccountState.SignedOut, manager.state.value)
    assertNull(store.session)
  }

  @Test
  fun signingOutForgetsTheSessionAndTellsTheServer() = runTest {
    manager.signInWithGoogle("google")

    manager.signOut()

    assertEquals(AccountState.SignedOut, manager.state.value)
    assertEquals("/v1/auth/sign-out", calls.last().substringBefore(' '))
    assertFailsWith<AccountException> { manager.authorized { it } }
  }

  @Test
  fun withoutAServerAccountsAreUnavailable() = runTest {
    val offline = AccountManager(null, store)

    offline.load()

    assertEquals(AccountState.Unavailable, offline.state.value)
    assertEquals(
      AccountFailure.NotConfigured,
      assertFailsWith<AccountException> { offline.signInWithGoogle("google") }.failure,
    )
  }

  @Test
  fun otherFailuresOfTheCallPassThrough() = runTest {
    manager.signInWithGoogle("google")

    assertFailsWith<ApiRequestException> {
      manager.authorized { throw ApiRequestException(400, "bad") }
    }
    assertEquals(0, refreshes)
  }

  @Test
  fun theDesktopStoreKeepsTheSessionInAFileOnlyTheUserCanRead() = runTest {
    val dir = Files.createTempDirectory("mon-session").toFile()
    val file = File(dir, "session.json")
    val fileStore = FileSessionStore(file)
    val session = StoredSession("acc", null, "a", 1, "r")

    fileStore.save(session)

    assertEquals(session, fileStore.load())
    assertEquals(
      "rw-------",
      java.nio.file.attribute.PosixFilePermissions.toString(
        Files.getPosixFilePermissions(file.toPath())
      ),
    )
    fileStore.clear()
    assertNull(fileStore.load())
    dir.deleteRecursively()
  }
}
