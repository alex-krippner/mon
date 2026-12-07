package com.akrippner.mon.feature.account

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IdTokenNonceTest {
  private fun token(payload: String): String {
    val encoder = Base64.getUrlEncoder().withoutPadding()
    return listOf("""{"alg":"RS256"}""", payload, "signature").joinToString(".") {
      if (it == "signature") it else encoder.encodeToString(it.encodeToByteArray())
    }
  }

  @Test
  fun readsTheNonceClaim() {
    assertEquals("abc", idTokenNonce(token("""{"sub":"1","nonce":"abc"}""")))
  }

  @Test
  fun aTokenWithoutANonceHasNone() {
    assertNull(idTokenNonce(token("""{"sub":"1"}""")))
  }

  @Test
  fun garbageHasNone() {
    assertNull(idTokenNonce("not-a-token"))
    assertNull(idTokenNonce(""))
  }
}
