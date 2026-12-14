package com.akrippner.mon.core.sync

import com.akrippner.mon.core.network.api.model.AccountDto
import com.akrippner.mon.core.network.api.model.AppliedDto
import com.akrippner.mon.core.network.api.model.Collection
import com.akrippner.mon.core.network.api.model.DevSignInRequest
import com.akrippner.mon.core.network.api.model.GoogleSignInRequest
import com.akrippner.mon.core.network.api.model.ReadingData
import com.akrippner.mon.core.network.api.model.ReadingRecord
import com.akrippner.mon.core.network.api.model.ReviewLogData
import com.akrippner.mon.core.network.api.model.ReviewLogRecord
import com.akrippner.mon.core.network.api.model.SavedWordData
import com.akrippner.mon.core.network.api.model.SavedWordRecord
import com.akrippner.mon.core.network.api.model.SessionResponse
import com.akrippner.mon.core.network.api.model.SyncRequest
import com.akrippner.mon.core.network.api.model.SyncResponse
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import java.io.IOException
import kotlinx.serialization.json.Json

/**
 * An in-memory stand-in for Mon's server that follows the sync rules of ADR 10 (the Python
 * service's `SyncService`, which its own tests pin down): versions per account, last write wins
 * with `baseVersion`, a device's own writes left out of its pulls, small pages. Every Google ID
 * token signs in to one account; a dev sign-in signs in to `dev-<name>`. [online] false makes every
 * request fail as if offline.
 */
class FakeMonServer(private val pageRecords: Int = 3) {
  var online = true
  private var counter = 0L
  private val records = mutableMapOf<Pair<Collection, String>, Stored>()
  private val json = Json { ignoreUnknownKeys = true }

  private data class Stored(
    val collection: Collection,
    val id: String,
    val version: Long,
    val updatedAt: Long,
    val deleted: Boolean,
    val data: Any?,
    val device: String,
  )

  private data class Incoming(
    val collection: Collection,
    val id: String,
    val baseVersion: Long?,
    val updatedAt: Long,
    val deleted: Boolean,
    val data: Any?,
  )

  val engine = MockEngine { request -> handle(request) }

  /** The records the server holds, for assertions. */
  fun deleted(collection: Collection, id: String): Boolean? = records[collection to id]?.deleted

  private fun MockRequestHandleScope.handle(request: HttpRequestData): HttpResponseData {
    if (!online) throw IOException("offline")
    val body = (request.body as? OutgoingContent.ByteArrayContent)?.bytes()?.decodeToString()
    return when (request.url.encodedPath) {
      "/v1/auth/google" -> {
        json.decodeFromString<GoogleSignInRequest>(body!!)
        ok(
          json.encodeToString(
            SessionResponse(
              account = AccountDto(id = "account-1", email = "a@example.com"),
              accessToken = "access",
              accessTokenExpiresIn = 900,
              refreshToken = "refresh",
            )
          )
        )
      }
      "/v1/auth/dev" -> {
        val name = json.decodeFromString<DevSignInRequest>(body!!).name
        ok(
          json.encodeToString(
            SessionResponse(
              account = AccountDto(id = "dev-$name", email = null),
              accessToken = "access-$name",
              accessTokenExpiresIn = 900,
              refreshToken = "refresh-$name",
            )
          )
        )
      }
      "/v1/auth/sign-out" -> respond("", HttpStatusCode.NoContent)
      "/v1/sync" -> ok(json.encodeToString(sync(json.decodeFromString<SyncRequest>(body!!))))
      else -> respond("", HttpStatusCode.NotFound)
    }
  }

  private fun MockRequestHandleScope.ok(text: String) =
    respond(text, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))

  private fun sync(request: SyncRequest): SyncResponse {
    val changes =
      request.readings.orEmpty().map {
        Incoming(
          Collection.READINGS,
          it.id,
          it.baseVersion,
          it.updatedAt,
          it.deleted ?: false,
          it.data,
        )
      } +
        request.savedWords.orEmpty().map {
          Incoming(
            Collection.SAVED_WORDS,
            it.id,
            it.baseVersion,
            it.updatedAt,
            it.deleted ?: false,
            it.data,
          )
        } +
        request.reviewLogs.orEmpty().map {
          Incoming(
            Collection.REVIEW_LOGS,
            it.id,
            it.baseVersion,
            it.updatedAt,
            it.deleted ?: false,
            it.data,
          )
        }
    val applied = mutableListOf<Stored>()
    val rejected = mutableSetOf<Pair<Collection, String>>()
    for (change in changes) {
      val key = change.collection to change.id
      val current = records[key]
      val accepts =
        current == null ||
          change.baseVersion == current.version ||
          change.updatedAt > current.updatedAt ||
          (change.updatedAt == current.updatedAt && change.deleted && !current.deleted)
      if (!accepts) {
        rejected += key
        continue
      }
      counter++
      val stored =
        Stored(
          change.collection,
          change.id,
          counter,
          change.updatedAt,
          change.deleted,
          if (change.deleted) null else change.data,
          request.deviceId,
        )
      records[key] = stored
      applied += stored
      rejected -= key
    }
    val since = if (request.cursor <= counter) request.cursor else 0
    val all =
      records.values
        .filter { it.version > since && it.device != request.deviceId }
        .sortedBy { it.version }
    val page = all.take(pageRecords)
    val hasMore = all.size > page.size
    val winners = rejected.map { records.getValue(it) }
    val answer = winners + page.filter { (it.collection to it.id) !in rejected }
    return SyncResponse(
      cursor = if (hasMore) page.last().version else counter,
      hasMore = hasMore,
      applied =
        applied.map { AppliedDto(collection = it.collection, id = it.id, version = it.version) },
      readings =
        answer
          .filter { it.collection == Collection.READINGS }
          .map {
            ReadingRecord(
              id = it.id,
              version = it.version,
              updatedAt = it.updatedAt,
              deleted = it.deleted,
              data = it.data as ReadingData?,
            )
          },
      savedWords =
        answer
          .filter { it.collection == Collection.SAVED_WORDS }
          .map {
            SavedWordRecord(
              id = it.id,
              version = it.version,
              updatedAt = it.updatedAt,
              deleted = it.deleted,
              data = it.data as SavedWordData?,
            )
          },
      reviewLogs =
        answer
          .filter { it.collection == Collection.REVIEW_LOGS }
          .map {
            ReviewLogRecord(
              id = it.id,
              version = it.version,
              updatedAt = it.updatedAt,
              deleted = it.deleted,
              data = it.data as ReviewLogData?,
            )
          },
    )
  }
}
