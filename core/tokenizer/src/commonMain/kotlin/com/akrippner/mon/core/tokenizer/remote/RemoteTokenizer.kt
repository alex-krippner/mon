package com.akrippner.mon.core.tokenizer.remote

import com.akrippner.mon.core.model.data.Language
import com.akrippner.mon.core.model.data.MonToken
import com.akrippner.mon.core.network.ApiRequestException
import com.akrippner.mon.core.network.ApiUnavailableException
import com.akrippner.mon.core.network.MonApi
import com.akrippner.mon.core.tokenizer.Tokenizer
import com.akrippner.mon.core.tokenizer.TokenizerUnavailableException

/** The problem `type` of a 400 from `POST /v1/tokenize` for a language the server doesn't offer. */
private const val UNSUPPORTED_LANGUAGE = "unsupported-language"

/** What a [RemoteTokenizer] tells its provider. */
internal interface RemoteTokenizerListener {
  /** The server could not answer; it may be back later. */
  suspend fun onUnavailable()

  /** The server now answers with another tokenizer (a new dictionary or model version). */
  suspend fun onTokenizerChanged()
}

/**
 * Tokenizes [language] on Mon's server. [id] is the server's tokenizer id, e.g.
 * `sudachipy-core@20260428`; it is stored with the tokens, so the answer must carry the same id.
 */
internal class RemoteTokenizer(
  override val language: Language,
  override val id: String,
  private val api: MonApi,
  private val listener: RemoteTokenizerListener,
) : Tokenizer {

  override suspend fun tokenize(text: String): List<MonToken> =
    splitText(text, MonApi.MAX_TEXT_CHARS).flatMap { piece -> tokenizePiece(piece) }

  private suspend fun tokenizePiece(piece: String): List<MonToken> {
    val response =
      try {
        api.tokenize(language.tag, piece)
      } catch (e: ApiUnavailableException) {
        listener.onUnavailable()
        throw TokenizerUnavailableException("Mon's server can't tokenize right now", e)
      } catch (e: ApiRequestException) {
        if (e.status == 400 && e.type == UNSUPPORTED_LANGUAGE) {
          // The server no longer offers the language. Ask again what it offers; the new list
          // won't contain it, so this does not repeat. Any other 400 (a proxy, another layer) says
          // nothing about the language and is a failure of this text like the rest.
          listener.onTokenizerChanged()
          throw TokenizerUnavailableException("Mon's server no longer tokenizes $language", e)
        }
        // Anything else (its tokenizer failed on this text, or a contract mismatch) fails this
        // text only, and announces nothing: a change would retry at once, again and again.
        throw IllegalStateException("Mon's server could not tokenize this text ($id)", e)
      }
    if (response.tokenizerId != id) {
      listener.onTokenizerChanged()
      throw TokenizerUnavailableException(
        "Mon's server changed its tokenizer from $id to ${response.tokenizerId}"
      )
    }
    val tokens =
      response.tokens.map {
        MonToken(
          surface = it.surface,
          dictionaryForm = it.dictionaryForm,
          // The app shows no furigana for a blank reading; the server sends null for none.
          pronunciation = it.pronunciation ?: "",
          partOfSpeech = it.partOfSpeech,
        )
      }
    // The reader draws the text by joining the surfaces, so they must be the text.
    check(tokens.joinToString("") { it.surface } == piece) {
      "Mon's server returned tokens that do not cover the text ($id)"
    }
    return tokens
  }
}

/**
 * Pieces of at most [maxChars] characters that join back to [text]: whole lines where possible,
 * otherwise hard cuts that never split a surrogate pair.
 */
internal fun splitText(text: String, maxChars: Int): List<String> {
  if (text.length <= maxChars) return listOf(text)
  val pieces = mutableListOf<String>()
  val current = StringBuilder()
  for (line in text.splitToLinesKeepingBreaks()) {
    if (current.isNotEmpty() && current.length + line.length > maxChars) {
      pieces += current.toString()
      current.clear()
    }
    var rest = line
    while (rest.length > maxChars) {
      var cut = maxChars
      if (rest[cut - 1].isHighSurrogate()) cut--
      pieces += rest.substring(0, cut)
      rest = rest.substring(cut)
    }
    current.append(rest)
  }
  if (current.isNotEmpty()) pieces += current.toString()
  return pieces
}

private fun String.splitToLinesKeepingBreaks(): List<String> {
  val lines = mutableListOf<String>()
  var start = 0
  for (i in indices) {
    if (this[i] == '\n') {
      lines += substring(start, i + 1)
      start = i + 1
    }
  }
  if (start < length) lines += substring(start)
  return lines
}
