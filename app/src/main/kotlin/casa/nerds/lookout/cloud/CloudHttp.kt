package casa.nerds.lookout.cloud

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtIOException
import casa.nerds.lookout.text.txt
import java.util.Base64
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** The cloud answered and said no to the credentials: they are wrong, revoked or spent, and the person signs in again. */
class CredentialsRefused(txt: Txt) : TxtIOException(txt)

/** The status and the body of one call. Neither is ever logged: a body may hold a token. */
internal data class Answer(val code: Int, val body: String) {
  override fun toString() = "Answer(code=$code, <redacted>)"
}

internal fun OkHttpClient.answer(request: Request): Answer = newCall(request).execute().use { Answer(it.code, it.body.string()) }

internal val cloudJson = Json {
  ignoreUnknownKeys = true
  explicitNulls = false
}

internal fun <T> decode(serializer: KSerializer<T>, body: String): T? =
  try {
    cloudJson.decodeFromString(serializer, body)
  } catch (e: SerializationException) {
    null
  } catch (e: IllegalArgumentException) {
    null
  }

/**
 * An answer that is not the one hoped for: refused credentials for a 4xx (the cloud's own words
 * in [said] when it gave some), a failure to retry for anything else, a request timeout (408) and a
 * rate limit (429) included. [what] names the call.
 */
internal fun failure(answer: Answer, what: Txt, said: String?): java.io.IOException =
  when {
    answer.code == 408 || answer.code == 429 -> TxtIOException(txt(R.string.cloud_http, what, answer.code))
    answer.code in 400..499 && !said.isNullOrEmpty() -> CredentialsRefused(txt(R.string.cloud_refused, what, said))
    answer.code in 400..499 -> CredentialsRefused(txt(R.string.cloud_refused_http, what, answer.code))
    answer.code in 200..299 -> TxtIOException(txt(R.string.cloud_unreadable, what))
    else -> TxtIOException(txt(R.string.cloud_http, what, answer.code))
  }

/** One string claim of a JWT, its signature unchecked: only shown, never trusted. */
internal fun jwtClaim(token: String?, vararg names: String): String? {
  val payload = token?.split('.')?.takeIf { it.size == 3 }?.get(1) ?: return null
  val claims =
    try {
      Json.parseToJsonElement(Base64.getUrlDecoder().decode(payload.trimEnd('=')).decodeToString()) as? JsonObject
    } catch (e: IllegalArgumentException) {
      null
    } catch (e: SerializationException) {
      null
    } ?: return null
  return names.firstNotNullOfOrNull { name -> (claims[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotEmpty() } }
}
