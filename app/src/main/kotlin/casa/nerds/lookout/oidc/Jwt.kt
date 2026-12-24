package casa.nerds.lookout.oidc

import java.util.Base64
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** What Lookout reads of a token; the times are in seconds since the epoch. */
data class IdClaims(val subject: String?, val email: String?, val expiresAt: Long?, val nonce: String?, val issuedAt: Long? = null) {
  /** Who the token names, for a person: the email when the token has one. */
  val who: String?
    get() = email ?: subject
}

/**
 * Reads the claims of a JWT. The signature is not checked: the API server checks it on every
 * request, and Lookout only shows the claims and plans the next refresh from them.
 */
object Jwt {

  /** Null when [token] is not three base64url parts around a JSON object. */
  fun claims(token: String): IdClaims? {
    val parts = token.split('.')
    if (parts.size != 3) return null
    val payload =
      try {
        Json.parseToJsonElement(Base64.getUrlDecoder().decode(parts[1].trimEnd('=')).decodeToString()) as? JsonObject
      } catch (e: IllegalArgumentException) {
        null
      } catch (e: SerializationException) {
        null
      } ?: return null
    fun text(name: String) = (payload[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotEmpty() }
    // A NumericDate may be written with a fraction.
    fun date(name: String) = (payload[name] as? JsonPrimitive)?.let { it.longOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toLong() }
    return IdClaims(subject = text("sub"), email = text("email"), expiresAt = date("exp"), nonce = text("nonce"), issuedAt = date("iat"))
  }
}
