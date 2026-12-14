package com.akrippner.mon.core.account

import kotlinx.serialization.Serializable

/** The tokens of a signed-in account, as kept on the device (ADR 9). */
@Serializable
data class StoredSession(
  val accountId: String,
  val email: String?,
  val accessToken: String,
  /** When [accessToken] expires, in milliseconds since epoch. */
  val accessTokenExpiresAt: Long,
  val refreshToken: String,
)

/**
 * Keeps the session between app starts. The refresh token is a credential: the Android store
 * encrypts it with a key in the Android Keystore, the desktop store writes a file only the user can
 * read.
 */
interface SessionStore {
  /** The stored session, or null if there is none or it can't be read. */
  suspend fun load(): StoredSession?

  suspend fun save(session: StoredSession)

  suspend fun clear()
}
