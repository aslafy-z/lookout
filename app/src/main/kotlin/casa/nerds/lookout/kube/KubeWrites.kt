package casa.nerds.lookout.kube

import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** A change the user asked for, described so the confirmation sheet can name it. */
sealed interface WriteAction {
  val namespace: String
  val name: String

  data class Restart(val kind: String, override val namespace: String, override val name: String) : WriteAction

  data class Scale(val kind: String, override val namespace: String, override val name: String, val from: Int, val to: Int) : WriteAction

  /** Deleting a pod its controller recreates: a restart of one pod. */
  data class DeletePod(override val namespace: String, override val name: String) : WriteAction
}

/**
 * The calls that change the objects of a cluster. Each one can run as a server-side dry run
 * first, and every change carries the field manager "lookout" so it shows up as such. What a
 * command does inside a container goes through [KubeExec], which has no dry run.
 */
class KubeWrites(private val server: String, private val http: OkHttpClient) {

  suspend fun apply(action: WriteAction, dryRun: Boolean) {
    when (action) {
      is WriteAction.Restart -> {
        val type = type(action.kind)
        // What `kubectl rollout restart` does: a new pod template annotation starts a rollout.
        val body = """{"spec":{"template":{"metadata":{"annotations":{"kubectl.kubernetes.io/restartedAt":"${Instant.now()}"}}}}}"""
        send("PATCH", type.path(action.namespace, action.name), body, STRATEGIC_MERGE, dryRun)
      }
      is WriteAction.Scale -> {
        val type = type(action.kind)
        send("PATCH", type.path(action.namespace, action.name) + "/scale", """{"spec":{"replicas":${action.to}}}""", MERGE, dryRun)
      }
      is WriteAction.DeletePod -> send("DELETE", ResourceTypes.forKind("Pod")!!.path(action.namespace, action.name), null, null, dryRun)
    }
  }

  private fun type(kind: String): ResourceType {
    require(kind in RESTARTABLE) { "$kind cannot be restarted or scaled" }
    return ResourceTypes.forKind(kind)!!
  }

  private suspend fun send(method: String, path: String, body: String?, contentType: String?, dryRun: Boolean) =
    withContext(Dispatchers.IO) {
      val query = buildString {
        append("?fieldManager=lookout")
        if (dryRun) append("&dryRun=All")
      }
      val requestBody = body?.toRequestBody(contentType!!.toMediaType())
      val request = Request.Builder().url(server + path + query).header("Accept", "application/json").method(method, requestBody).build()
      http.newCall(request).execute().use { response -> if (!response.isSuccessful) throw KubeApiException.from(response) }
    }

  companion object {
    val RESTARTABLE = setOf("Deployment", "StatefulSet", "DaemonSet")
    private const val STRATEGIC_MERGE = "application/strategic-merge-patch+json"
    private const val MERGE = "application/merge-patch+json"
  }
}
