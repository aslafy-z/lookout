package casa.nerds.lookout.cloud

import casa.nerds.lookout.R
import casa.nerds.lookout.text.TxtIOException
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * The DigitalOcean API calls `doctl kubernetes cluster kubeconfig exec-credential` makes: the
 * credentials of one cluster for an API token, a bearer token that DigitalOcean renews on each
 * call and that lasts until its `expires_at` (seven days at the time of writing).
 */
class DigitalOceanApi(private val http: OkHttpClient, private val base: String = "https://api.digitalocean.com") {

  /** The token of the cluster [clusterId] and when it ends (epoch seconds). */
  fun clusterToken(apiToken: String, clusterId: String): Pair<String, Long?> {
    val answer = get("/v2/kubernetes/clusters/$clusterId/credentials", apiToken)
    val credentials = decode(Credentials.serializer(), answer.body)
    if (answer.code != 200 || credentials == null) throw failure(answer, txt(R.string.cloud_what_digitalocean), decode(Error.serializer(), answer.body)?.message)
    val token = credentials.token?.takeIf { it.isNotEmpty() } ?: throw TxtIOException(txt(R.string.cloud_digitalocean_no_token))
    return token to credentials.expiresAt?.let { runCatching { Instant.parse(it).epochSecond }.getOrNull() }
  }

  /** The email of the account the API token belongs to; null when it cannot be read. */
  fun accountEmail(apiToken: String): String? =
    runCatching { get("/v2/account", apiToken).takeIf { it.code == 200 }?.let { decode(Account.serializer(), it.body)?.account?.email } }.getOrNull()

  private fun get(path: String, apiToken: String): Answer = http.answer(Request.Builder().url(base + path).header("Authorization", "Bearer $apiToken").header("Accept", "application/json").get().build())

  @Serializable private data class Credentials(val token: String? = null, @SerialName("expires_at") val expiresAt: String? = null)

  @Serializable private data class Error(val id: String? = null, val message: String? = null)

  @Serializable private data class Account(val account: Who? = null)

  @Serializable private data class Who(val email: String? = null)
}
