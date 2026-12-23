package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.checkTxt
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import java.net.URLEncoder
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** A node shell pod could not be started; the message says why, in the cluster's words where it gave any. */
class NodeShellException(txt: Txt) : TxtException(txt)

/** Where a node shell pod stands: [running], or not yet or no longer ([ended]), with the kubelet's [reason] and [message]. */
data class NodeShellState(val running: Boolean, val ended: Boolean = false, val reason: String? = null, val message: String? = null)

/**
 * A pod with the label of a node shell, as the cluster lists it. [created] is its creation time as
 * the API server writes it. [built] when it is what Lookout creates: anyone who may create a pod
 * can write the label, and a shell opened in theirs is theirs to read.
 */
data class NodeShellPod(val namespace: String, val name: String, val node: String, val phase: String, val created: String?, val built: Boolean = true) {
  val running: Boolean get() = phase == "Running"
}

/**
 * Node shells: what `kubectl debug node/<name>` does. A privileged pod pinned to one node, in
 * the node's process, network and IPC namespaces, with the node's root at [HOST_PATH]. A shell
 * then opens in its container like in any other. Every such pod carries [LABEL], and only pods
 * that carry one of [LABELS] are listed here or deleted by Lookout.
 */
class KubeNodeShell(private val server: String, private val http: OkHttpClient) {

  /**
   * Creates the pod [name] in [namespace] on [node] running [image], or with [dryRun] only has
   * the API server check that it would. Fails in the API server's words when it is refused
   * (rights, Pod Security, admission).
   */
  suspend fun create(namespace: String, name: String, node: String, image: String, dryRun: Boolean): Sent =
    withContext(Dispatchers.IO) {
      val path = createPath(namespace)
      val body = pod(name, namespace, node, image)
      val request =
        Request.Builder()
          .url(server + path + "?fieldManager=lookout" + if (dryRun) "&dryRun=All" else "")
          .header("Accept", "application/json")
          .post(body.toRequestBody(JSON.toMediaType()))
          .build()
      http.newCall(request).execute().use { response -> if (!response.isSuccessful) throw KubeApiException.from(response) }
      Sent("POST", path, body)
    }

  /** Returns once the container of the pod [name] runs; fails with [explain]'s words when it cannot start, or after [START_POLLS] looks. */
  suspend fun awaitRunning(namespace: String, name: String) {
    var last = NodeShellState(running = false)
    repeat(START_POLLS) {
      last = state(get(ResourceTypes.forKind("Pod")!!.path(namespace, name)))
      if (last.running) return
      if (last.ended || last.reason in KubeDebug.FATAL_REASONS) throw NodeShellException(explain(last))
      delay(POLL_MS)
    }
    throw NodeShellException(txt(R.string.node_shell_not_running_yet, name) + last.reason?.let { " ($it)" }.orEmpty())
  }

  /**
   * Every node shell pod of the cluster that is not being deleted, the oldest first. One list per
   * key of [LABELS], each with that key's existence selector: a label selector cannot ask for one
   * key or another.
   */
  suspend fun list(): List<NodeShellPod> = pods(*LABELS.map { get(listPath(it)) }.toTypedArray())

  private suspend fun get(path: String): JsonObject =
    withContext(Dispatchers.IO) {
      http.newCall(Request.Builder().url(server + path).header("Accept", "application/json").build()).execute().use { response ->
        if (!response.isSuccessful) throw KubeApiException.from(response)
        KubeClient.json.decodeFromString(JsonObject.serializer(), response.body.string())
      }
    }

  companion object {
    const val DEFAULT_IMAGE = "busybox:stable"
    const val DEFAULT_NAMESPACE = "default"
    const val NAME_PREFIX = "lookout-node-"

    /** The label of every node shell pod Lookout creates: what tells them from anyone else's pods. */
    const val LABEL = "lookout.nerds.casa/node-shell"

    /** The label of node shell pods created by older builds, which may still be kept on a cluster. */
    const val OLD_LABEL = "lookout.casa.nerds/node-shell"

    /** The labels that mark a pod as a node shell of Lookout's, for listing and deleting. */
    val LABELS = listOf(LABEL, OLD_LABEL)

    /** The one container of a node shell pod. */
    const val CONTAINER = "shell"

    /** Where the node's root file system is mounted in the container. */
    const val HOST_PATH = "/host"

    /** How long the pod lasts: its command sleeps that long, and the kubelet ends the pod after as long, started or not. */
    const val SLEEP_SECONDS = 3600

    /** The longest name a pod gets here, so that it also fits a label value and a host name. */
    const val MAX_NAME = 63

    private const val SUFFIX_LENGTH = 5
    private const val NAME_CHARS = "abcdefghijklmnopqrstuvwxyz0123456789"
    private const val JSON = "application/json"
    private const val POLL_MS = 1_000L
    private const val START_POLLS = 90

    @OptIn(ExperimentalSerializationApi::class)
    private val pretty = Json {
      prettyPrint = true
      prettyPrintIndent = "  "
    }

    /** Five random characters that tell the node shell pods of one node apart. */
    fun newSuffix(): String = List(SUFFIX_LENGTH) { NAME_CHARS[Random.nextInt(NAME_CHARS.length)] }.joinToString("")

    /** `lookout-node-<node>-<suffix>`, with [node] cut so that the whole stays within [MAX_NAME] characters and remains a valid name. */
    fun name(node: String, suffix: String): String {
      val room = MAX_NAME - NAME_PREFIX.length - 1 - suffix.length
      return NAME_PREFIX + node.take(room).trimEnd('-', '.') + "-" + suffix
    }

    /** Where the pods of every namespace that carry the label [key] are listed. */
    fun listPath(key: String): String = "/api/v1/pods?labelSelector=" + URLEncoder.encode(key, "UTF-8")

    /** Where pods of [namespace] are created. */
    fun createPath(namespace: String): String = "/api/v1/namespaces/$namespace/pods"

    /**
     * What lets the pod stay on a node whatever its taints: one toleration without a key matches
     * every taint, those of a cordoned or unready node and those added while the shell is open.
     */
    fun tolerations(): JsonArray = buildJsonArray { addJsonObject { put("operator", "Exists") } }

    /**
     * The Pod [name] of [namespace]: [image] sleeping for an hour on [node], privileged, in the
     * node's process, network and IPC namespaces, with the node's root at [HOST_PATH]. It is
     * never restarted, and ends after an hour whether or not it started.
     */
    fun pod(name: String, namespace: String, node: String, image: String): String =
      pretty.encodeToString(
        JsonObject.serializer(),
        buildJsonObject {
          put("apiVersion", "v1")
          put("kind", "Pod")
          putJsonObject("metadata") {
            put("name", name)
            put("namespace", namespace)
            putJsonObject("labels") { put(LABEL, "true") }
          }
          putJsonObject("spec") {
            put("nodeName", node)
            put("hostPID", true)
            put("hostNetwork", true)
            put("hostIPC", true)
            put("restartPolicy", "Never")
            put("activeDeadlineSeconds", SLEEP_SECONDS)
            put("tolerations", tolerations())
            putJsonArray("containers") {
              addJsonObject {
                put("name", CONTAINER)
                put("image", image)
                putJsonArray("command") {
                  add("sleep")
                  add(SLEEP_SECONDS.toString())
                }
                putJsonObject("securityContext") { put("privileged", true) }
                putJsonArray("volumeMounts") {
                  addJsonObject {
                    put("name", "host")
                    put("mountPath", HOST_PATH)
                  }
                }
              }
            }
            putJsonArray("volumes") {
              addJsonObject {
                put("name", "host")
                putJsonObject("hostPath") { put("path", "/") }
              }
            }
          }
        },
      )

    /** Whether Lookout created [pod]: it carries one of [LABELS]. */
    fun owned(pod: JsonObject): Boolean = obj(obj(pod, "metadata"), "labels")?.keys?.any { it in LABELS } == true

    /** Whether [pod] is what [pod] makes: named by Lookout, in the node's processes, with a privileged [CONTAINER] on the node's root. One who can create that has the machine already. */
    fun built(pod: JsonObject): Boolean {
      val spec = obj(pod, "spec") ?: return false
      val named = obj(pod, "metadata")?.let { text(it, "name") }.orEmpty().startsWith(NAME_PREFIX)
      val shell = items(spec, "containers").singleOrNull()?.takeIf { text(it, "name") == CONTAINER } ?: return false
      val root = items(spec, "volumes").filter { v -> obj(v, "hostPath")?.let { text(it, "path") } == "/" }.mapNotNull { text(it, "name") }
      return named &&
        text(spec, "hostPID") == "true" &&
        obj(shell, "securityContext")?.let { text(it, "privileged") } == "true" &&
        items(shell, "volumeMounts").any { text(it, "name") in root && text(it, "mountPath") == HOST_PATH }
    }

    /**
     * The options that delete [pod] and no other: the pod read just now, by its UID. Fails,
     * before anything is sent, for a pod Lookout did not create. With [dryRun] they ask for a
     * dry run themselves: the API server reads the options of a delete from its body when it
     * has one, and then ignores the `dryRun` of the query.
     */
    fun deleteOptions(pod: JsonObject, dryRun: Boolean = false): String {
      val name = obj(pod, "metadata")?.let { text(it, "name") }.orEmpty()
      checkTxt(owned(pod)) { txt(R.string.node_shell_not_owned, name, LABEL) }
      val uid = obj(pod, "metadata")?.let { text(it, "uid") }
      return buildJsonObject {
          put("apiVersion", "v1")
          put("kind", "DeleteOptions")
          uid?.let { putJsonObject("preconditions") { put("uid", it) } }
          if (dryRun) putJsonArray("dryRun") { add("All") }
        }
        .toString()
    }

    /** The node shell pods of the pod [lists] that are not being deleted, each once, the oldest first. */
    fun pods(vararg lists: JsonObject): List<NodeShellPod> =
      lists.flatMap { (it["items"] as? JsonArray).orEmpty() }
        .mapNotNull { it as? JsonObject }
        .filter { owned(it) }
        .mapNotNull { pod ->
          val meta = obj(pod, "metadata") ?: return@mapNotNull null
          if (text(meta, "deletionTimestamp") != null) return@mapNotNull null
          NodeShellPod(
            namespace = text(meta, "namespace") ?: return@mapNotNull null,
            name = text(meta, "name") ?: return@mapNotNull null,
            node = obj(pod, "spec")?.let { text(it, "nodeName") }.orEmpty(),
            phase = obj(pod, "status")?.let { text(it, "phase") } ?: "Pending",
            created = text(meta, "creationTimestamp"),
            built = built(pod),
          )
        }
        .distinctBy { it.namespace to it.name }
        .sortedBy { it.created.orEmpty() }

    /** Where [pod] stands, as the kubelet reports it and its container. */
    fun state(pod: JsonObject): NodeShellState {
      val status = obj(pod, "status") ?: return NodeShellState(running = false)
      val container = (status["containerStatuses"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.firstOrNull()?.let { obj(it, "state") }
      val terminated = container?.let { obj(it, "terminated") }
      val detail = terminated ?: container?.let { obj(it, "waiting") }
      val reason = text(status, "reason") ?: detail?.let { text(it, "reason") }
      val message = text(status, "message") ?: detail?.let { text(it, "message") }
      val ended = text(status, "phase") in ENDED_PHASES || terminated != null
      if (!ended && container?.let { obj(it, "running") } != null) return NodeShellState(running = true)
      return NodeShellState(running = false, ended = ended, reason = reason, message = message)
    }

    /** Why a pod in [state] does not run, in plain words, then the kubelet's own. */
    fun explain(state: NodeShellState): Txt {
      val plain =
        when (state.reason) {
          "ErrImagePull", "ImagePullBackOff" -> R.string.node_shell_cannot_pull
          "InvalidImageName" -> R.string.node_shell_image_name
          "ErrImageNeverPull" -> R.string.node_shell_never_pull
          "CreateContainerConfigError", "CreateContainerError" -> R.string.node_shell_not_created
          "RunContainerError" -> R.string.node_shell_not_started
          "DeadlineExceeded" -> R.string.node_shell_deadline
          "Evicted" -> R.string.node_shell_evicted
          "Completed" -> R.string.node_shell_completed
          null -> R.string.node_shell_stopped_at_once
          else -> R.string.node_shell_does_not_run
        }
      return txt(plain) + (state.reason?.let { " ($it)" }.orEmpty() + state.message?.let { ": $it" }.orEmpty())
    }

    private val ENDED_PHASES = setOf("Succeeded", "Failed")

    private fun items(parent: JsonObject, field: String): List<JsonObject> = (parent[field] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

    private fun obj(parent: JsonObject?, field: String): JsonObject? = parent?.get(field) as? JsonObject

    private fun text(obj: JsonObject, field: String): String? = runCatching { obj[field]?.jsonPrimitive?.contentOrNull }.getOrNull()
  }
}
