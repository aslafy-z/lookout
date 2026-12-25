package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/** A debug container does not run; the message says why, in the cluster's words where it gave any. [over] when it never will: it ended. */
class DebugContainerException(txt: Txt, val over: Boolean = false) : TxtException(txt)

/** Where a debug container stands: [running], or not yet or no longer, with the kubelet's [reason] and [message]. */
data class DebugState(val running: Boolean, val terminated: Boolean = false, val reason: String? = null, val message: String? = null)

/**
 * Debug containers: an ephemeral container added to a running pod, to get a shell next to a
 * container whose image has none. Kubernetes has no call to remove one: it stays in the pod's
 * spec until the pod is replaced, so each sleeps for [SLEEP_SECONDS] and then stops.
 */
class KubeDebug(private val server: String, private val http: OkHttpClient) {

  /** The debug container Lookout added for [container] of [pod] that runs now, if there is one; without a [container], any it added. */
  suspend fun running(namespace: String, pod: String, container: String?): String? = running(get(namespace, pod), container)

  /**
   * Adds the debug container [name] running [image] to [pod], sharing the processes of
   * [container], or of none when it is null, or with [dryRun] only has the API server check that it would. Fails in the API
   * server's words when the patch is refused (rights, admission).
   */
  suspend fun add(namespace: String, pod: String, container: String?, name: String, image: String, dryRun: Boolean): Sent =
    withContext(Dispatchers.IO) {
      val path = patchPath(namespace, pod)
      val body = patch(name, image, container)
      val request =
        Request.Builder()
          .url(ApiPath.url(server, path + "?fieldManager=lookout" + if (dryRun) "&dryRun=All" else ""))
          .header("Accept", "application/json")
          .patch(OnceBody.json(body, STRATEGIC_MERGE))
          .build()
      http.newCall(request).execute().use { response -> if (!response.isSuccessful) throw KubeApiException.from(response) }
      Sent("PATCH", path, body)
    }

  /** Returns once the debug container [name] of [pod] runs; fails in the kubelet's words when it cannot start, or when it still does not run at the end of [awaitStart]. */
  suspend fun awaitRunning(namespace: String, pod: String, name: String) {
    var last = DebugState(running = false)
    val start =
      awaitStart {
        last = state(get(namespace, pod), name)
        if (!last.running && (last.terminated || last.reason in FATAL_REASONS))
          throw DebugContainerException(listOfNotNull(last.reason, last.message).joinToString(": ").ifEmpty { null }?.let(::raw) ?: txt(R.string.debug_container_stopped_at_once), over = last.terminated)
        last.running
      }
    if (!start.runs) throw DebugContainerException(txt(R.string.debug_container_not_running_yet, name) + (start.silence?.message ?: last.reason)?.let { " ($it)" }.orEmpty())
  }

  private suspend fun get(namespace: String, pod: String): JsonObject =
    withContext(Dispatchers.IO) {
      http.newCall(Request.Builder().url(ApiPath.url(server, ResourceTypes.forKind("Pod")!!.path(namespace, pod))).header("Accept", "application/json").build()).execute().use { response ->
        if (!response.isSuccessful) throw KubeApiException.from(response)
        KubeClient.json.decodeFromString(JsonObject.serializer(), response.body.string())
      }
    }

  companion object {
    const val DEFAULT_IMAGE = "busybox:stable"
    const val NAME_PREFIX = "lookout-debug-"
    const val SLEEP_SECONDS = 3600

    private const val NAME_CHARS = "abcdefghijklmnopqrstuvwxyz0123456789"
    private const val STRATEGIC_MERGE = "application/strategic-merge-patch+json"

    /** The user and group the debug container runs as: `nobody`, so that it passes `runAsNonRoot` with an image built to run as root. */
    private const val NOBODY = 65534

    /** Waiting reasons that waiting longer does not cure. */
    internal val FATAL_REASONS = setOf("ErrImagePull", "ImagePullBackOff", "InvalidImageName", "ErrImageNeverPull", "CreateContainerConfigError", "CreateContainerError", "RunContainerError")

    /** A name for a new debug container, told apart from the others of its pod by five random characters. */
    fun newName(): String = NAME_PREFIX + List(5) { NAME_CHARS[Random.nextInt(NAME_CHARS.length)] }.joinToString("")

    /** The subresource ephemeral containers are added through. */
    fun patchPath(namespace: String, pod: String): String = ResourceTypes.forKind("Pod")!!.path(namespace, pod) + "/ephemeralcontainers"

    /**
     * The strategic merge patch that adds the debug container [name]: [image] sleeping for an
     * hour in the process namespace of [target], with the security context the `restricted` Pod
     * Security Standard asks of a container (not root, no privilege escalation, no capabilities,
     * the runtime's default seccomp profile). Without a target it has processes of its own only:
     * the runtime starts no container next to one that does not run.
     */
    fun patch(name: String, image: String, target: String?): String =
      buildJsonObject {
          putJsonObject("spec") {
            putJsonArray("ephemeralContainers") {
              addJsonObject {
                  put("name", name)
                  put("image", image)
                  putJsonArray("command") {
                    add("sleep")
                    add(SLEEP_SECONDS.toString())
                  }
                  target?.let { put("targetContainerName", it) }
                  putJsonObject("securityContext") {
                    put("runAsNonRoot", true)
                    put("runAsUser", NOBODY)
                    put("runAsGroup", NOBODY)
                    put("allowPrivilegeEscalation", false)
                    putJsonObject("capabilities") { putJsonArray("drop") { add("ALL") } }
                    putJsonObject("seccompProfile") { put("type", "RuntimeDefault") }
                  }
              }
            }
          }
        }
        .toString()

    /** The debug container of [pod] that Lookout added for [target], or for any without a target, and that runs now: the first the pod lists, if several do. */
    fun running(pod: JsonObject, target: String?): String? =
      list(pod["spec"], "ephemeralContainers")
        .filter { text(it, "name")?.startsWith(NAME_PREFIX) == true && (target == null || text(it, "targetContainerName") == target) }
        .mapNotNull { text(it, "name") }
        .firstOrNull { state(pod, it).running }

    /** Where the ephemeral container [name] of [pod] stands, as the kubelet reports it. */
    fun state(pod: JsonObject, name: String): DebugState {
      val state = list(pod["status"], "ephemeralContainerStatuses").firstOrNull { text(it, "name") == name }?.get("state") as? JsonObject ?: return DebugState(running = false)
      if (state["running"] is JsonObject) return DebugState(running = true)
      val terminated = state["terminated"] as? JsonObject
      val detail = terminated ?: state["waiting"] as? JsonObject
      return DebugState(running = false, terminated = terminated != null, reason = detail?.let { text(it, "reason") }, message = detail?.let { text(it, "message") })
    }

    private fun list(parent: Any?, field: String): List<JsonObject> = ((parent as? JsonObject)?.get(field) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

    private fun text(obj: JsonObject, field: String): String? = runCatching { obj[field]?.jsonPrimitive?.contentOrNull }.getOrNull()
  }
}
