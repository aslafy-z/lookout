package casa.nerds.lookout.cloud.aws

import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** An AWS access key, with the session token of temporary credentials. */
data class AwsCredentials(val accessKeyId: String, val secretAccessKey: String, val sessionToken: String? = null) {
  override fun toString() = "AwsCredentials(<redacted>)"
}

/** One request to sign: [headers] by lowercase name, [query] raw (not yet encoded), [payloadHash] the hex SHA-256 of the body. */
data class AwsRequest(
  val method: String,
  /** The host as the request sends it, with its port when not the default one. */
  val host: String,
  val path: String = "/",
  val query: List<Pair<String, String>> = emptyList(),
  val headers: Map<String, String> = emptyMap(),
  val payloadHash: String = SigV4.EMPTY_SHA256,
)

/**
 * Signature Version 4 of AWS
 * (https://docs.aws.amazon.com/IAM/latest/UserGuide/reference_sigv-create-signed-request.html),
 * in an Authorization header or in the query of a presigned URL. Only what STS needs: the path
 * is used as given, never normalized.
 */
class SigV4(private val credentials: AwsCredentials, private val region: String, private val service: String) {

  /** The headers to add to [request] for it to carry its signature: the date, the session token, and Authorization. */
  fun sign(request: AwsRequest, at: Instant): Map<String, String> {
    val date = AMZ_DATE.format(at)
    val added = buildMap {
      put("x-amz-date", date)
      credentials.sessionToken?.let { put("x-amz-security-token", it) }
    }
    val headers = canonicalHeaders(request.headers + ("host" to request.host) + added)
    val signed = headers.keys.joinToString(";")
    val canonical = canonicalRequest(request.method, request.path, canonicalQuery(request.query), headers, signed, request.payloadHash)
    val signature = signature(canonical, date)
    return added + ("authorization" to "$ALGORITHM Credential=${credentials.accessKeyId}/${scope(date)}, SignedHeaders=$signed, Signature=$signature")
  }

  /**
   * The query of [request] presigned for [expiresSeconds], in the order the AWS SDKs write it:
   * the request's own parameters, then the signing ones, the signature last. Values are raw.
   * Every header of [request] is signed and has to be sent with the URL.
   */
  fun presign(request: AwsRequest, at: Instant, expiresSeconds: Long): List<Pair<String, String>> {
    val date = AMZ_DATE.format(at)
    val headers = canonicalHeaders(request.headers + ("host" to request.host))
    val signed = headers.keys.joinToString(";")
    val query =
      request.query +
        listOfNotNull(
          "X-Amz-Algorithm" to ALGORITHM,
          "X-Amz-Credential" to "${credentials.accessKeyId}/${scope(date)}",
          "X-Amz-Date" to date,
          "X-Amz-SignedHeaders" to signed,
          "X-Amz-Expires" to expiresSeconds.toString(),
          credentials.sessionToken?.let { "X-Amz-Security-Token" to it },
        )
    val canonical = canonicalRequest(request.method, request.path, canonicalQuery(query), headers, signed, request.payloadHash)
    return query + ("X-Amz-Signature" to signature(canonical, date))
  }

  private fun scope(amzDate: String) = "${amzDate.take(8)}/$region/$service/aws4_request"

  private fun signature(canonicalRequest: String, amzDate: String): String {
    val toSign = listOf(ALGORITHM, amzDate, scope(amzDate), sha256Hex(canonicalRequest.toByteArray())).joinToString("\n")
    return hex(hmac(signingKey(credentials.secretAccessKey, amzDate.take(8), region, service), toSign))
  }

  companion object {
    const val ALGORITHM = "AWS4-HMAC-SHA256"

    /** The hash of an empty body. */
    val EMPTY_SHA256: String = sha256Hex(ByteArray(0))

    private val AMZ_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)

    fun canonicalRequest(method: String, path: String, query: String, headers: Map<String, String>, signedHeaders: String, payloadHash: String): String =
      listOf(method, path, query, headers.entries.joinToString("") { (k, v) -> "$k:$v\n" }, signedHeaders, payloadHash).joinToString("\n")

    /** Names lowercased and sorted, values trimmed with their inner runs of spaces made one. */
    private fun canonicalHeaders(headers: Map<String, String>): Map<String, String> =
      headers.entries.associate { (k, v) -> k.lowercase() to v.trim().replace(Regex(" +"), " ") }.toSortedMap()

    fun canonicalQuery(query: List<Pair<String, String>>): String =
      query.map { (k, v) -> encode(k) to encode(v) }.sortedWith(compareBy({ it.first }, { it.second })).joinToString("&") { (k, v) -> "$k=$v" }

    /** RFC 3986 percent-encoding as SigV4 asks: every byte but the unreserved characters, in upper-case hex. */
    fun encode(value: String): String =
      buildString {
        for (b in value.toByteArray(Charsets.UTF_8)) {
          val c = b.toInt() and 0xff
          if (c in 'A'.code..'Z'.code || c in 'a'.code..'z'.code || c in '0'.code..'9'.code || c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code) append(c.toChar())
          else append('%').append("%02X".format(c))
        }
      }

    fun signingKey(secret: String, date: String, region: String, service: String): ByteArray =
      listOf(date, region, service, "aws4_request").fold(("AWS4$secret").toByteArray()) { key, part -> hmac(key, part) }

    fun sha256Hex(data: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(data))

    private fun hmac(key: ByteArray, data: String): ByteArray = Mac.getInstance("HmacSHA256").run {
      init(SecretKeySpec(key, "HmacSHA256"))
      doFinal(data.toByteArray())
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
  }
}
