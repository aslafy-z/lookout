// Ported in part from kubenav (https://github.com/kubenav/kubenav), lib/services/providers/google_service.dart, getTokensFromCode and getTokensFromRefreshToken.
// MIT License, Copyright (c) 2026 Rico Berger: see THIRD_PARTY_NOTICES at the root of this repository.
package casa.nerds.lookout.cloud

import casa.nerds.lookout.R
import casa.nerds.lookout.oidc.AuthCode
import casa.nerds.lookout.oidc.AuthRequest
import casa.nerds.lookout.text.txt
import okhttp3.OkHttpClient

/**
 * Google's OAuth 2.0 for an installed app, as `gcloud auth login` signs in: the authorization
 * code flow with PKCE on a loopback redirect, for the cloud-platform scope. Google takes such a
 * redirect from an OAuth client of the Desktop type only, which the person creates in a
 * project of theirs: Lookout ships no client of its own. The access token is what
 * `gke-gcloud-auth-plugin` hands kubectl.
 */
class GoogleOAuth(
  http: OkHttpClient,
  private val authorizationEndpoint: String = "https://accounts.google.com/o/oauth2/v2/auth",
  tokenEndpoint: String = "https://oauth2.googleapis.com/token",
) {
  private val endpoint = OAuthEndpoint(http, tokenEndpoint)

  /** The address to open in the browser; `access_type=offline` and `prompt=consent` so a refresh token comes back every time. */
  fun authorizationUrl(clientId: String, request: AuthRequest): String {
    val query =
      listOf(
          "response_type" to "code",
          "client_id" to clientId,
          "redirect_uri" to request.redirectUri,
          "scope" to SCOPES,
          "state" to request.state,
          "nonce" to request.nonce,
          "code_challenge" to AuthCode.challenge(request.verifier),
          "code_challenge_method" to "S256",
          "access_type" to "offline",
          "prompt" to "consent",
        )
        .joinToString("&") { (k, v) -> k + "=" + AuthCode.enc(v) }
    return "$authorizationEndpoint?$query"
  }

  fun exchange(clientId: String, clientSecret: String, code: String, request: AuthRequest, now: Long): OAuthTokens =
    endpoint.tokens(
      mapOf("grant_type" to "authorization_code", "code" to code, "redirect_uri" to request.redirectUri, "code_verifier" to request.verifier, "client_id" to clientId, "client_secret" to clientSecret),
      now,
      txt(R.string.cloud_what_google_sign_in),
    )

  fun refresh(clientId: String, clientSecret: String, refreshToken: String, now: Long): OAuthTokens =
    endpoint.tokens(
      mapOf("grant_type" to "refresh_token", "refresh_token" to refreshToken, "client_id" to clientId, "client_secret" to clientSecret),
      now,
      txt(R.string.cloud_what_google_renewal),
      previousRefresh = refreshToken,
    )

  companion object {
    const val SCOPES = "openid email https://www.googleapis.com/auth/cloud-platform"
  }
}
