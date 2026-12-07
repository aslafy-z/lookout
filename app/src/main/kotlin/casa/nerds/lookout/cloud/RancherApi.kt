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

  /** The username of the key's owner; [CredentialsRefused] when Rancher does not take the key. [base] is `https://<rancher host>`. */
  fun owner(base: String, apiKey: String): String? {
    val answer = http.answer(Request.Builder().url("$base/v3/users?me=true").header("Authorization", "Bearer $apiKey").header("Accept", "application/json").get().build())
    if (answer.code != 200) throw failure(answer, txt(R.string.cloud_what_rancher), decode(Error.serializer(), answer.body)?.message)
    return decode(Users.serializer(), answer.body)?.data?.firstOrNull()?.let { it.username ?: it.name }
  }

  @Serializable private data class Users(val data: List<User> = emptyList())

  @Serializable private data class User(val username: String? = null, val name: String? = null)

  @Serializable private data class Error(val message: String? = null)
}
