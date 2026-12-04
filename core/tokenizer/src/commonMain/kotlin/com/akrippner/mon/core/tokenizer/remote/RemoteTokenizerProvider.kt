package com.akrippner.mon.core.tokenizer.remote

import co.touchlab.kermit.Logger
import com.akrippner.mon.core.model.data.Language
import com.akrippner.mon.core.network.ApiRequestException
import com.akrippner.mon.core.network.ApiUnavailableException
import com.akrippner.mon.core.network.MonApi
import com.akrippner.mon.core.tokenizer.Tokenizer
import com.akrippner.mon.core.tokenizer.TokenizerProvider
import com.akrippner.mon.core.tokenizer.TokenizerUnavailableException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val log = Logger.withTag("RemoteTokenizerProvider")

/**
 * The tokenizers of Mon's server. The app adapts to what the server offers: it asks `GET
 * /v1/tokenizers` and keeps the answer until a call fails or the server's tokenizer changes.
 *
 * When the server can't be reached, it says so ([TokenizerUnavailableException]) and checks
 * `/ready` in the background, waiting [firstRetry] and then twice as long each time, up to
 * [maxRetry]. Once the server answers, [changes] emits, so pending readings get their tokens
 * without restarting the app.
 */
internal class RemoteTokenizerProvider(
  private val api: MonApi,
  private val scope: CoroutineScope,
  private val firstRetry: Duration = 30.seconds,
  private val maxRetry: Duration = 5.minutes,
  private val changeCooldown: Duration = 30.seconds,
) : TokenizerProvider, RemoteTokenizerListener {
  private val mutex = Mutex()
  private var offered: Map<Language, Tokenizer>? = null
  private var probe: Job? = null
  private var cooldown: Job? = null
  private var changeWaiting = false
  private val generation = MutableStateFlow(0)

  /** Emits once when collected, then whenever the server is back or offers other tokenizers. */
  override val changes: Flow<Unit> = generation.map {}

  override suspend fun tokenizerFor(language: Language): Tokenizer? =
    mutex
      .withLock {
        // While the server is known to be down, answer at once: adding a reading must not wait for
        // a connection timeout. The probe announces when it is back.
        if (offered == null && probe?.isActive == true) {
          throw TokenizerUnavailableException("Mon's server is not reachable yet")
        }
        offered ?: load().also { offered = it }
      }[language]

  /** Called with [mutex] held. */
  private suspend fun load(): Map<Language, Tokenizer> =
    try {
      api
        .tokenizers()
        .mapNotNull { dto ->
          // A language this app version doesn't know yet is skipped.
          Language.fromTagOrNull(dto.language)?.let { it to RemoteTokenizer(it, dto.id, api, this) }
        }
        .toMap()
    } catch (e: ApiUnavailableException) {
      startProbe()
      throw TokenizerUnavailableException("Mon's server can't be reached", e)
    } catch (e: ApiRequestException) {
      startProbe()
      throw TokenizerUnavailableException("Mon's server refused to list its tokenizers", e)
    }

  override suspend fun onUnavailable() {
    mutex.withLock {
      offered = null
      startProbe()
    }
  }

  override suspend fun onTokenizerChanged() {
    mutex.withLock {
      offered = null
      announceChange()
    }
  }

  /**
   * Called with [mutex] held. Announces at once, then at most once per [changeCooldown]:
   * announcements in between merge into one at the end of it. A server that keeps answering with
   * other tokenizers than it lists (two versions behind one load balancer, during a rolling deploy)
   * would otherwise make every announcement start a new run at once, again and again.
   */
  private fun announceChange() {
    if (cooldown?.isActive == true) {
      changeWaiting = true
      return
    }
    generation.update { it + 1 }
    cooldown =
      scope.launch {
        delay(changeCooldown)
        mutex.withLock {
          cooldown = null
          if (changeWaiting) {
            changeWaiting = false
            announceChange()
          }
        }
      }
  }

  /** Called with [mutex] held. */
  private fun startProbe() {
    if (probe?.isActive == true) return
    probe =
      scope.launch {
        var wait = firstRetry
        while (true) {
          delay(wait)
          if (api.ready()) {
            log.i { "Mon's server is back" }
            // Forget this probe before announcing: a collector that reacts at once must not still
            // find the server "not reachable yet" because the probe has not finished.
            mutex.withLock { probe = null }
            generation.update { it + 1 }
            return@launch
          }
          wait = (wait * 2).coerceAtMost(maxRetry)
        }
      }
  }
}
