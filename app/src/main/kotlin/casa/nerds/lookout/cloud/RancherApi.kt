package casa.nerds.lookout.cloud

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * The one Rancher call Lookout makes: who an API key belongs to, which also tells that Rancher
 * takes it. The key itself is the bearer token of the cluster's `/k8s/clusters/` address.
 */
class RancherApi(private val http: OkHttpClient) {

  /**
   * The username of the key's owner; [CredentialsRefused] when Rancher does not take the key.
   * [base] is `https://<rancher host>`. A key scoped to a cluster works only under that
   * cluster's address, so when Rancher has nothing for it, it is tried on [clusterId]; its owner is
   * then not known.
   */
  fun owner(base: String, apiKey: String, clusterId: String? = null): String? {
    val answer = http.answer(get("$base/v3/users?me=true", apiKey))
    if (answer.code == 200) return decode(Users.serializer(), answer.body)?.data?.firstOrNull()?.let { it.username ?: it.name }
    val refused = failure(answer, txt(R.string.cloud_what_rancher), decode(Error.serializer(), answer.body)?.message)
    if (clusterId == null || answer.passing || answer.code !in 400..499) throw refused
    if (http.answer(get("$base/k8s/clusters/$clusterId/api", apiKey)).code != 200) throw refused
    return null
  }

  private fun get(url: String, apiKey: String) = Request.Builder().url(url).header("Authorization", "Bearer $apiKey").header("Accept", "application/json").get().build()

  @Serializable private data class Users(val data: List<User> = emptyList())

  @Serializable private data class User(val username: String? = null, val name: String? = null)

  @Serializable private data class Error(val message: String? = null)
}
