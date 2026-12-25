package casa.nerds.lookout.cloud.aws

import casa.nerds.lookout.R
import casa.nerds.lookout.cloud.Answer
import casa.nerds.lookout.cloud.answer
import casa.nerds.lookout.cloud.failure
import casa.nerds.lookout.text.TxtIOException
import casa.nerds.lookout.text.txt
import java.net.URI
import java.time.Instant
import java.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Temporary credentials and when they end, in epoch seconds. */
data class Expiring(val credentials: AwsCredentials, val expiresAt: Long)

/**
 * The STS calls Lookout makes: AssumeRole and GetSessionToken, signed in a header, and
 * GetCallerIdentity through the very URL an EKS token wraps, which says who the token is for.
 * [endpoint] gives the STS address of a region for the first two.
 */
class Sts(private val http: OkHttpClient, private val endpoint: (String) -> String = EksToken::stsEndpoint) {

  /**
   * The ARN STS names for an EKS [token] of [clusterId]: the token's own URL, sent as the API
   * server sends it, so the check covers the very token the cluster gets.
   */
  fun callerArn(token: String, clusterId: String): String {
    val url = Base64.getUrlDecoder().decode(token.removePrefix(EksToken.PREFIX)).decodeToString()
    val answer = http.answer(Request.Builder().url(url).header(EksToken.CLUSTER_HEADER, clusterId).get().build())
    if (answer.code != 200) throw stsFailure(answer, R.string.cloud_what_aws_identity)
    return Xml.tag(answer.body, "Arn") ?: throw failure(answer, txt(R.string.cloud_what_aws_identity), null)
  }

  /** Assumes [roleArn] with [credentials] for an hour, with the [externalId] its trust policy asks for. */
  fun assumeRole(credentials: AwsCredentials, roleArn: String, region: String, at: Instant, externalId: String? = null): Expiring =
    temporary(
      credentials,
      region,
      at,
      R.string.cloud_what_aws_assume_role,
      listOf("Action" to "AssumeRole", "Version" to "2011-06-15", "RoleArn" to roleArn, "RoleSessionName" to "lookout-${at.epochSecond}", "DurationSeconds" to "3600") + listOfNotNull(externalId?.let { "ExternalId" to it }),
    )

  /**
   * The credentials of the user of an access key once the MFA device [serial] of that user gave
   * [code], for 12 hours: the roles assumed with them count as asked with MFA.
   */
  fun sessionToken(credentials: AwsCredentials, serial: String, code: String, region: String, at: Instant): Expiring =
    temporary(credentials, region, at, R.string.cloud_what_aws_mfa, listOf("Action" to "GetSessionToken", "Version" to "2011-06-15", "DurationSeconds" to "43200", "SerialNumber" to serial, "TokenCode" to code))

  /** The temporary credentials STS answers to [form], signed with [credentials]; [what] names the call when it fails. */
  private fun temporary(credentials: AwsCredentials, region: String, at: Instant, what: Int, form: List<Pair<String, String>>): Expiring {
    val body = form.joinToString("&") { (k, v) -> SigV4.encode(k) + "=" + SigV4.encode(v) }.toByteArray()
    val base = URI(endpoint(region))
    val host = base.host + (if (base.port == -1) "" else ":${base.port}")
    val contentType = "application/x-www-form-urlencoded; charset=utf-8"
    val signed = SigV4(credentials, region, "sts").sign(AwsRequest("POST", host, "/", headers = mapOf("content-type" to contentType), payloadHash = SigV4.sha256Hex(body)), at)
    val request = Request.Builder().url("${base.scheme}://$host/").post(body.toRequestBody(contentType.toMediaType()))
    signed.forEach { (k, v) -> request.header(k, v) }
    val answer = http.answer(request.build())
    if (answer.code != 200) throw stsFailure(answer, what)
    val id = Xml.tag(answer.body, "AccessKeyId")
    val secret = Xml.tag(answer.body, "SecretAccessKey")
    val token = Xml.tag(answer.body, "SessionToken")
    val expiration = Xml.tag(answer.body, "Expiration")?.let { runCatching { Instant.parse(it).epochSecond }.getOrNull() }
    if (id == null || secret == null || token == null || expiration == null) throw failure(answer, txt(what), null)
    return Expiring(AwsCredentials(id, secret, token), expiration)
  }

  private fun stsFailure(answer: Answer, what: Int): java.io.IOException {
    val said = listOfNotNull(Xml.tag(answer.body, "Code"), Xml.tag(answer.body, "Message")).joinToString(": ").ifEmpty { null }
    // STS throttles with a 400 too: that says nothing of the credentials.
    if (Xml.tag(answer.body, "Code") == "Throttling") return TxtIOException(txt(R.string.cloud_http, txt(what), answer.code))
    return failure(answer, txt(what), said)
  }
}

/** The text of the first element of a name in an AWS XML answer, unescaped; the answers are small and flat enough for this. */
internal object Xml {
  fun tag(xml: String, name: String): String? =
    Regex("<$name>(.*?)</$name>", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1)?.let(::unescape)?.trim()?.takeIf { it.isNotEmpty() }

  private fun unescape(text: String) = text.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
}
