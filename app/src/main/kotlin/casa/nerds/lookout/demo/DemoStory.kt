package casa.nerds.lookout.demo

import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * The demo cluster on the day the README's on-call journey is filmed: what [DemoApi] answers
 * once the app is started with the `demo_story` extra. It is the quiet day of [DemoQuiet] with
 * one thing wrong, and all of it is made up from the data set, which stays as captured.
 *
 * Before: the sync [BAD_SYNC] of the Argo CD app [APP] put the `-cuda` image on [WORKLOAD],
 * minutes ago; its pod crashes as in the demo, the Deployment has the ReplicaSet of its working
 * revision next to the new one, and the app is Degraded.
 *
 * The journey has one change, and the story plays it: [DemoApi] answers it as sent and the
 * day moves on, a [Step] at a time, as Argo CD would write it. No other change is taken. On
 * [Road.ROLLBACK] the app syncs by hand and the change is its rollback to the deployment
 * before: a sync runs, the workload rolls out the image that worked, and the app stays out of
 * sync. On [Road.REVERT] the app syncs by itself and the change is a refresh, after a revert
 * that Git is said to hold: the app is compared again, found out of sync with [REVERT], syncs
 * it by itself and is healthy. A sync applies the app's resources in three waves.
 *
 * [ticks] counts the nanoseconds the steps take: the demo's clock may be held still.
 */
class DemoStory(val road: Road, private val ticks: () -> Long = System::nanoTime) {

  enum class Road(val extra: String) {
    ROLLBACK("rollback"),
    REVERT("revert"),
  }

  /** When the journey's change was played, by the demo's clock; null before it. */
  @Volatile
  var playedAt: Instant? = null
    private set

  /** Whether the request is the one change of the journey, not yet played. */
  fun plays(method: String, key: String, namespace: String?, name: String?, body: String?): Boolean =
    playedAt == null && method == "PATCH" && key == APPS && namespace == APP_NAMESPACE && name == APP && body.orEmpty().contains(if (road == Road.ROLLBACK) "\"operation\"" else REFRESH)

  fun played(at: Instant) {
    playedTick = ticks()
    playedAt = at
  }

  @Volatile private var playedTick = 0L

  /** Where the day is, each step lasting what its name says below. */
  enum class Step {
    /** The change is not played. */
    BEFORE,

    /** The refresh is asked: its annotation is on the app. */
    REFRESHING,

    /** The controller compared the app with Git: out of sync with the revert. */
    COMPARED,

    /** A sync runs: the first wave is applied. */
    APPLYING,

    /** The second wave is applied, and the sync waits for the workload, which rolls out. */
    WAITING,

    /** The sync succeeded and the workload runs. */
    DONE,
  }

  fun step(): Step {
    if (playedAt == null) return Step.BEFORE
    val elapsed = Duration.ofNanos(ticks() - playedTick)
    val compared = if (road == Road.REVERT) REFRESHING + COMPARED else Duration.ZERO
    return when {
      road == Road.REVERT && elapsed < REFRESHING -> Step.REFRESHING
      elapsed < compared -> Step.COMPARED
      elapsed < compared + APPLYING -> Step.APPLYING
      elapsed < compared + APPLYING + WAITING -> Step.WAITING
      else -> Step.DONE
    }
  }

  /**
   * The objects of the list [key] (`group/version/plural`) on the story day, from the [objects]
   * held. The times it writes are as of [capturedAt]; what the played change dates is written
   * [shift] before its moment, so it reads at that moment once the answer is moved.
   */
  fun list(key: String, objects: List<JsonObject>, capturedAt: Instant, shift: Duration): List<JsonObject> {
    val calm = DemoQuiet.list(key, objects, capturedAt)
    val mine = objects.filter { name(it).orEmpty().startsWith(WORKLOAD) }
    val step = step()
    val played = playedAt?.minus(shift)
    // The workload changes once the sync applied it, with the second wave.
    val at = played.takeIf { step >= Step.WAITING }
    val settled = step == Step.DONE
    return when (key) {
      "apps/v1/deployments" -> calm + mine.map { deployment(it, capturedAt, at, settled) }
      "apps/v1/replicasets" -> calm + mine.flatMap { listOf(failingSet(it, at), workingSet(it, capturedAt, at, settled)) }
      "v1/pods" -> calm + mine.map { if (at == null) it else newPod(it, at, settled) }
      "v1/events" -> if (at != null) calm else calm + objects.filter { (it["involvedObject"] as? JsonObject)?.str("name").orEmpty().startsWith(WORKLOAD) }
      APPS -> calm.map { if (name(it) == APP) app(it, capturedAt, played, step) else it }
      else -> calm
    }
  }

  /** The row of the pod table for a pod the capture did not hold: the one the change starts. */
  fun row(pod: JsonObject): JsonObject? {
    if (name(pod) != RUNNING_POD) return null
    val status = pod["status"] as? JsonObject
    val running = status?.str("phase") == "Running"
    return buildJsonObject {
      put("cells", buildJsonArray { listOf(RUNNING_POD, if (running) "1/1" else "0/1", if (running) "Running" else "ContainerCreating", "0", "5s", status?.str("podIP").orEmpty(), (pod["spec"] as? JsonObject)?.str("nodeName").orEmpty(), "<none>", "<none>").forEach { add(JsonPrimitive(it)) } })
    }
  }

  /** Whether the log store of the story day holds the lines of the pod [name]: the runs of the crash loop stay in it. */
  fun stored(name: String): Boolean = name.startsWith(WORKLOAD)

  private fun deployment(d: JsonObject, capturedAt: Instant, at: Instant?, settled: Boolean): JsonObject {
    val revision = if (at == null) 2 else 3
    val told =
      d.at("metadata", "annotations", REVISION, value = JsonPrimitive(revision.toString()))
        .at("metadata", "generation", value = JsonPrimitive(revision))
        .at("metadata", "creationTimestamp", value = JsonPrimitive(created(capturedAt).toString()))
        // One pod with a volume of its own: the old pod leaves before the new one starts.
        .at("spec", "strategy", value = buildJsonObject { put("type", "Recreate") })
        .at("status", "observedGeneration", value = JsonPrimitive(revision))
    if (at == null) return told
    val status = buildJsonObject {
      put("observedGeneration", revision)
      put("replicas", 1)
      put("updatedReplicas", 1)
      if (settled) {
        put("readyReplicas", 1)
        put("availableReplicas", 1)
      } else put("unavailableReplicas", 1)
      put("conditions", buildJsonArray {
        if (settled) add(condition("Available", true, "MinimumReplicasAvailable", "Deployment has minimum availability.", at))
        else add(condition("Available", false, "MinimumReplicasUnavailable", "Deployment does not have minimum availability.", at))
        add(condition("Progressing", true, if (settled) "NewReplicaSetAvailable" else "ReplicaSetUpdated", "ReplicaSet \"$WORKING_SET\" ${if (settled) "has successfully progressed" else "is progressing"}.", at))
      })
    }
    return working(told).at("status", value = status)
  }

  /** The ReplicaSet of the `-cuda` image, the one the capture holds: the second revision, emptied by the change. */
  private fun failingSet(set: JsonObject, at: Instant?): JsonObject {
    val second = set.at("metadata", "annotations", REVISION, value = JsonPrimitive("2"))
    return if (at == null) second else second.at("spec", "replicas", value = JsonPrimitive(0)).at("status", value = buildJsonObject { put("observedGeneration", 2); put("replicas", 0) })
  }

  /** The ReplicaSet of the image that worked, made from the one held: empty before the change, the third revision with its pod after. */
  private fun workingSet(set: JsonObject, capturedAt: Instant, at: Instant?, settled: Boolean): JsonObject {
    val replicas = if (at == null) 0 else 1
    val status = buildJsonObject {
      put("observedGeneration", 2)
      put("replicas", replicas)
      if (at != null) put("fullyLabeledReplicas", 1)
      if (settled) {
        put("readyReplicas", 1)
        put("availableReplicas", 1)
      }
    }
    return working(set)
      .at("metadata", "name", value = JsonPrimitive(WORKING_SET))
      .at("metadata", "uid", value = JsonPrimitive(WORKING_SET_UID))
      .at("metadata", "creationTimestamp", value = JsonPrimitive(created(capturedAt).toString()))
      .at("metadata", "annotations", REVISION, value = JsonPrimitive(if (at == null) "1" else "3"))
      .at("metadata", "labels", HASH, value = JsonPrimitive(WORKING_HASH))
      .at("spec", "selector", "matchLabels", HASH, value = JsonPrimitive(WORKING_HASH))
      .at("spec", "template", "metadata", "labels", HASH, value = JsonPrimitive(WORKING_HASH))
      .at("spec", "replicas", value = JsonPrimitive(replicas))
      .at("status", value = status)
  }

  /** The pod of [workingSet], started by the change, made from the pod that crashed: its container being created, then running once [settled]. */
  private fun newPod(pod: JsonObject, at: Instant, settled: Boolean): JsonObject {
    val time = JsonPrimitive(at.toString())
    val owner = ((pod.path("metadata", "ownerReferences") as? JsonArray)?.firstOrNull() as? JsonObject ?: JsonObject(emptyMap())) + ("name" to JsonPrimitive(WORKING_SET)) + ("uid" to JsonPrimitive(WORKING_SET_UID))
    val status = pod["status"] as? JsonObject ?: JsonObject(emptyMap())
    val state = buildJsonObject { if (settled) putJsonObject("running") { put("startedAt", at.toString()) } else putJsonObject("waiting") { put("reason", "ContainerCreating") } }
    val container =
      ((status["containerStatuses"] as? JsonArray)?.firstOrNull() as? JsonObject ?: JsonObject(emptyMap())).let { c ->
        JsonObject(c - "lastState" - "containerID" + mapOf("image" to JsonPrimitive(c.str("image").orEmpty().removeSuffix(BAD_SUFFIX)), "ready" to JsonPrimitive(settled), "started" to JsonPrimitive(settled), "restartCount" to JsonPrimitive(0), "state" to state))
      }
    // A pod on its node whose container is not up yet is scheduled and initialized, and no more.
    val conditions =
      (status["conditions"] as? JsonArray).orEmpty().map { c ->
        val condition = c as JsonObject
        val met = settled || condition.str("type") in setOf("PodScheduled", "Initialized")
        JsonObject(condition - "message" - "reason" + mapOf("status" to JsonPrimitive(if (met) "True" else "False"), "lastTransitionTime" to time))
      }
    return working(pod)
      .at("metadata", "name", value = JsonPrimitive(RUNNING_POD))
      .at("metadata", "generateName", value = JsonPrimitive("$WORKING_SET-"))
      .at("metadata", "uid", value = JsonPrimitive(RUNNING_POD_UID))
      .at("metadata", "creationTimestamp", value = time)
      .at("metadata", "labels", HASH, value = JsonPrimitive(WORKING_HASH))
      .at("metadata", "ownerReferences", value = JsonArray(listOf(owner)))
      .at("status", value = JsonObject(status + mapOf("phase" to JsonPrimitive(if (settled) "Running" else "Pending"), "startTime" to time, "conditions" to JsonArray(conditions), "containerStatuses" to JsonArray(listOf(container)))))
  }

  /** [obj] with the image that worked in every container of its pod template, or of itself when it is a pod. */
  private fun working(obj: JsonObject): JsonObject {
    val spec = if (obj.path("spec", "template") != null) arrayOf("spec", "template", "spec", "containers") else arrayOf("spec", "containers")
    val containers = (obj.path(*spec) as? JsonArray).orEmpty().map { c -> (c as JsonObject).let { it + ("image" to JsonPrimitive(it.str("image").orEmpty().removeSuffix(BAD_SUFFIX))) } }
    return obj.at(*spec, value = JsonArray(containers))
  }

  private fun app(app: JsonObject, capturedAt: Instant, at: Instant?, step: Step): JsonObject {
    val manual = road == Road.ROLLBACK
    val by = if (manual) buildJsonObject { put("username", "admin") } else buildJsonObject { put("automated", true) }
    val synced = JsonPrimitive(capturedAt.minus(SINCE).toString())
    val history = (app.path("status", "history") as? JsonArray).orEmpty().map { it as JsonObject }.map { h -> h + ("initiatedBy" to by) }.map { h -> if (h.str("id") == BAD_SYNC.toString()) h + ("deployedAt" to synced) else h }
    val good = history.firstOrNull { it.str("id") == (BAD_SYNC - 1).toString() }
    val policy = (app.path("spec", "syncPolicy") as? JsonObject ?: JsonObject(emptyMap())).let { if (manual) JsonObject(it - "automated") else it }
    val told = app.at("spec", "syncPolicy", value = policy).at("status", "history", value = JsonArray(history)).at("status", "reconciledAt", value = synced)
    val broken =
      told
        .at("status", "health", value = buildJsonObject { put("status", "Degraded") })
        .at("status", "resources", value = resources(app, sync = "Synced", health = "Degraded", message = "Deployment \"$WORKLOAD\" exceeded its progress deadline"))
        .at("status", "operationState", "startedAt", value = synced)
        .at("status", "operationState", "finishedAt", value = synced)
    if (at == null || step == Step.BEFORE) return broken
    if (step == Step.REFRESHING) return broken.at("metadata", "annotations", REFRESH, value = JsonPrimitive("normal"))
    // The demo's clock may be held, so the sync is written as ending at the moment of the change and starting its length before:
    // nothing of it is dated after what the phone takes for now. Compared with Git again then: on the revert road Git has the revert.
    val time = JsonPrimitive(at.minus(APPLYING).minus(WAITING).toString())
    val revision = JsonPrimitive(if (manual) good?.str("revision").orEmpty() else REVERT)
    val found = broken.at("status", "reconciledAt", value = time).at("status", "sync", "status", value = JsonPrimitive("OutOfSync")).let { if (manual) it else it.at("status", "sync", "revision", value = JsonPrimitive(REVERT)) }
    if (step == Step.COMPARED) return found.at("status", "resources", value = resources(app, sync = "OutOfSync", health = "Degraded", message = "Deployment \"$WORKLOAD\" exceeded its progress deadline"))
    val asked = buildJsonObject {
      put("initiatedBy", if (manual) buildJsonObject { put("username", "lookout") } else by)
      putJsonObject("sync") { put("revision", revision) }
    }
    val waves = if (step == Step.APPLYING) 0L else if (step == Step.WAITING) 1L else Long.MAX_VALUE
    val result = buildJsonObject {
      put("revision", revision)
      put("resources", JsonArray((app.path("status", "resources") as? JsonArray).orEmpty().map { it as JsonObject }.filter { wave(it) <= waves }.map(::applied)))
    }
    val sync = if (manual) "OutOfSync" else "Synced"
    if (step != Step.DONE) {
      val running = buildJsonObject {
        put("phase", "Running")
        if (step == Step.WAITING) put("message", "waiting for healthy state of apps/Deployment/$WORKLOAD")
        put("startedAt", time)
        put("operation", asked)
        put("syncResult", result)
      }
      // While the first wave goes out the workload is as it was; then it rolls out.
      val state = if (step == Step.APPLYING) Triple("OutOfSync", "Degraded", "Deployment \"$WORKLOAD\" exceeded its progress deadline") else Triple(sync, "Progressing", "Waiting for rollout to finish: 0 of 1 updated replicas are available...")
      return found
        .at("operation", value = asked)
        .at("status", "sync", "status", value = JsonPrimitive(if (step == Step.APPLYING) "OutOfSync" else sync))
        .at("status", "health", value = buildJsonObject { put("status", state.second) })
        .at("status", "resources", value = resources(app, sync = state.first, health = state.second, message = state.third))
        .at("status", "operationState", value = running)
    }
    val ended = JsonPrimitive(at.toString())
    val last = buildJsonObject {
      put("id", BAD_SYNC + 1)
      put("revision", revision)
      put("deployedAt", ended)
      put("initiatedBy", if (manual) buildJsonObject { put("username", "lookout") } else by)
      good?.get("source")?.let { put("source", it) }
    }
    val operation = buildJsonObject {
      put("phase", "Succeeded")
      put("message", "successfully synced (all tasks run)")
      put("startedAt", time)
      put("finishedAt", ended)
      put("operation", asked)
      put("syncResult", result)
    }
    return found
      // Argo CD compares the app again once a sync has ended.
      .at("status", "reconciledAt", value = ended)
      .at("status", "history", value = JsonArray(history + last))
      .at("status", "sync", "status", value = JsonPrimitive(sync))
      .at("status", "health", value = buildJsonObject { put("status", "Healthy") })
      .at("status", "resources", value = resources(app, sync = sync, health = "Healthy", message = null))
      .at("status", "operationState", value = operation)
  }

  /** The sync wave of a resource of the app: what holds data and what answers first, then the workloads, then the routes to them. */
  private fun wave(resource: JsonObject): Long =
    when (resource.str("kind")) {
      "Deployment", "StatefulSet", "CronJob" -> 1
      "HTTPRoute" -> 2
      else -> 0
    }

  /** What a sync tells of a resource it applied. */
  private fun applied(resource: JsonObject): JsonObject = buildJsonObject {
    put("group", resource.str("group").orEmpty())
    put("version", "v1")
    put("kind", resource.str("kind").orEmpty())
    put("namespace", resource.str("namespace").orEmpty())
    put("name", resource.str("name").orEmpty())
    put("status", "Synced")
    put("syncPhase", "Sync")
    put("message", "${resource.str("kind").orEmpty().lowercase()}/${resource.str("name")} ${if (resource.str("name") == WORKLOAD) "configured" else "unchanged"}")
  }

  /** The resources of the app, each with its wave, and [WORKLOAD] in the states given: Argo CD compares and checks it as told. */
  private fun resources(app: JsonObject, sync: String, health: String, message: String?): JsonArray =
    JsonArray(
      (app.path("status", "resources") as? JsonArray).orEmpty().map { r ->
        val resource = (r as JsonObject).let { wave(it).takeIf { w -> w > 0 }?.let { w -> it + ("syncWave" to JsonPrimitive(w)) } ?: it }
        if (resource.str("name") != WORKLOAD || resource.str("kind") != "Deployment") resource
        else resource + ("status" to JsonPrimitive(sync)) + ("health" to buildJsonObject { put("status", health); message?.let { put("message", it) } })
      }
    )

  private fun condition(type: String, met: Boolean, reason: String, message: String, at: Instant): JsonObject = buildJsonObject {
    put("type", type)
    put("status", if (met) "True" else "False")
    put("reason", reason)
    put("message", message)
    put("lastTransitionTime", at.toString())
    put("lastUpdateTime", at.toString())
  }

  /** When the workload was created: with the deployment before [BAD_SYNC], days ago. */
  private fun created(capturedAt: Instant): Instant = capturedAt.minus(AGE)

  private fun name(obj: JsonObject): String? = obj.path("metadata", "name")?.let { (it as? JsonPrimitive)?.contentOrNull }

  private fun JsonObject.str(field: String): String? = (this[field] as? JsonPrimitive)?.contentOrNull

  private operator fun JsonObject.plus(field: Pair<String, JsonElement>): JsonObject = JsonObject(toMap() + field)

  private fun JsonObject.path(vararg keys: String): JsonElement? = keys.fold<String, JsonElement?>(this) { node, key -> (node as? JsonObject)?.get(key) }

  /** This object with [value] at the end of [keys], the objects on the way made when they are missing. */
  private fun JsonObject.at(vararg keys: String, value: JsonElement): JsonObject =
    if (keys.size == 1) this + (keys[0] to value)
    else this + (keys[0] to (this[keys[0]] as? JsonObject ?: JsonObject(emptyMap())).at(*keys.drop(1).toTypedArray(), value = value))

  companion object {
    /** The story of the [extra] of `demo_story`; null for any other word, which turns it off. */
    fun of(extra: String?): DemoStory? = Road.entries.firstOrNull { it.extra == extra }?.let { DemoStory(it) }

    const val APPS = "argoproj.io/v1alpha1/applications"
    const val APP = "media"
    const val APP_NAMESPACE = "argocd"
    const val WORKLOAD = "immich-machine-learning"

    /** The sync that brought the image that crashes: the last one the demo's app holds. */
    const val BAD_SYNC = 87

    /** The revision the app syncs once Git holds the revert. */
    const val REVERT = "e17c3a9d5b0f4c2a8e6d1f3b7a9c5e0d2f4b6a81"

    const val WORKING_HASH = "6c9f7d5b84"
    const val WORKING_SET = "$WORKLOAD-$WORKING_HASH"
    const val RUNNING_POD = "$WORKING_SET-x7k2p"
    private const val WORKING_SET_UID = "0d5b9c2e-7a41-4f63-9e18-3c6a2b7d4f90"
    private const val RUNNING_POD_UID = "8e2f6a1c-5b37-4d09-a4c2-9f1e7d3b6a52"
    private const val BAD_SUFFIX = "-cuda"
    private const val REVISION = "deployment.kubernetes.io/revision"
    private const val HASH = "pod-template-hash"
    private const val REFRESH = "argocd.argoproj.io/refresh"

    /** How long each step of the played change lasts: time for a page to show it, and for a film to catch it. */
    val REFRESHING: Duration = Duration.ofSeconds(10)
    val COMPARED: Duration = Duration.ofSeconds(10)
    val APPLYING: Duration = Duration.ofSeconds(10)
    val WAITING: Duration = Duration.ofSeconds(12)

    /** How long before the capture the bad sync went out: ten seconds before the pod that crashes was created. */
    private val SINCE: Duration = Duration.ofSeconds(676)

    /** How long before the capture the workload was created. */
    private val AGE: Duration = Duration.ofDays(6).plusSeconds(666)
  }
}
