package casa.nerds.lookout.oidc

import org.junit.Assert.assertEquals
import org.junit.Test

class TokenPlanTest {
  private val now = 10_000L

  @Test
  fun usesATokenWithTimeLeft() {
    assertEquals(TokenStep.USE, TokenPlan.decide(now + 3600, hasRefreshToken = true, now))
    assertEquals(TokenStep.USE, TokenPlan.decide(now + 61, hasRefreshToken = false, now))
    // A token without `exp` is used until the API server refuses it.
    assertEquals(TokenStep.USE, TokenPlan.decide(null, hasRefreshToken = true, now))
  }

  @Test
  fun renewsInsideTheMarginAndAfterExpiry() {
    assertEquals(TokenStep.REFRESH, TokenPlan.decide(now + 60, hasRefreshToken = true, now))
    assertEquals(TokenStep.REFRESH, TokenPlan.decide(now - 1, hasRefreshToken = true, now))
  }

  @Test
  fun withoutARefreshTokenTheTokenLastsUntilItExpires() {
    assertEquals(TokenStep.USE, TokenPlan.decide(now + 30, hasRefreshToken = false, now))
    assertEquals(TokenStep.SIGN_IN, TokenPlan.decide(now, hasRefreshToken = false, now))
    assertEquals(TokenStep.SIGN_IN, TokenPlan.decide(now - 500, hasRefreshToken = false, now))
  }

  @Test
  fun aRefusedTokenIsRenewedOrGivenUp() {
    assertEquals(TokenStep.REFRESH, TokenPlan.decide(now + 3600, hasRefreshToken = true, now, rejected = true))
    assertEquals(TokenStep.SIGN_IN, TokenPlan.decide(now + 3600, hasRefreshToken = false, now, rejected = true))
    assertEquals(TokenStep.SIGN_IN, TokenPlan.decide(null, hasRefreshToken = false, now, rejected = true))
  }
}
