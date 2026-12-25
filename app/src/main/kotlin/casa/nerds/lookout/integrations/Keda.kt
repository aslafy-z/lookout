package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Conditions.condition
import casa.nerds.lookout.integrations.Conditions.int
import casa.nerds.lookout.integrations.Conditions.isTrue
import casa.nerds.lookout.integrations.Conditions.namespace
import casa.nerds.lookout.integrations.Conditions.time
import casa.nerds.lookout.kube.Autoscalers
import casa.nerds.lookout.kube.CronSchedule
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.SaidAddresses
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.stat
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * KEDA: workloads that follow what waits for them (a queue, a topic, a query, the hour), down to
 * none. A ScaledObject has a HorizontalPodAutoscaler made for its workload and takes it to zero and
 * back itself; a ScaledJob starts Jobs. A TriggerAuthentication says where the triggers of either
 * read their credentials. Their conditions tell no time.
 */
object Keda {
  const val GROUP = "keda.sh"
  const val OBJECT = "ScaledObject"
  const val OBJECTS = "scaledobjects"
  const val JOB = "ScaledJob"
  const val JOBS = "scaledjobs"
  const val AUTH = "TriggerAuthentication"
  const val AUTHS = "triggerauthentications"
  const val CLUSTER_AUTH = "ClusterTriggerAuthentication"

  /** The label by which a Job names the ScaledJob that started it. */
  const val OF_JOB = "scaledjob.keda.sh/name"

  const val PAUSED = "autoscaling.keda.sh/paused"
  const val PAUSED_AT = "autoscaling.keda.sh/paused-replicas"
  private const val NOT_DOWN = "autoscaling.keda.sh/paused-scale-in"
  private const val NOT_UP = "autoscaling.keda.sh/paused-scale-out"
  private const val FORCED = "autoscaling.keda.sh/force-activation"

  /** What reads as false in an annotation; anything else is true, as KEDA takes it. */
  private val FALSE = setOf("0", "f", "F", "false", "FALSE", "False")

  /** The reasons by which KEDA 2.20.0 and 2.20.1 made a ScaledObject not Ready for a trouble of its HorizontalPodAutoscaler. */
  private val OF_AUTOSCALER = setOf("HPAMetricsUnavailable", "ScalingDegraded")

  /** What stands before the message of the autoscaler in that of the ScaledObject. */
  private const val NOT_SCALING = "HPA is not actively scaling: "

  private const val MAX = 100
  private const val POLLED = 30
  private const val COOLDOWN = 300

  /** The fields of a trigger that name what it looks at; none may hold a credential. */
  private val LOOKS_AT =
    setOf(
      "queueName", "queueNames", "queueURL", "destinationName", "topic", "topicName", "subscriptionName", "subscription", "consumerGroup", "listName", "stream", "streamName", "tableName",
      "blobContainerName", "bucketName", "podSelector", "resourceKind", "resourceName", "taskQueue", "tube", "watchKey", "eventHubName", "collection", "index", "metricName", "savedSearchName",
    )

  /** The fields of a trigger that hold the figure it is held to. */
  private val TARGETS =
    setOf(
      "threshold", "value", "targetValue", "queryValue", "targetQueryValue", "targetMetricValue", "thresholdValue", "queueLength", "listLength", "messageCount", "lagThreshold", "targetQueueSize", "queueDepth",
      "depthThreshold", "msgBacklogThreshold", "pendingEntriesCount", "streamLength", "lagCount", "shardCount", "blobCount", "objectCount", "targetObjectCount", "unprocessedEventThreshold",
      "changeFeedLagThreshold", "targetPipelinesQueueLength", "targetWorkflowQueueLength", "messageCountTarget", "messageSpoolUsageTarget", "messageReceiveRateTarget", "subscriptionSize",
    )

  private val QUERIES = setOf("query", "nrql", "metricSelector", "expression")

  /** Other fields of the triggers KEDA has that say how to read a figure, or as whom, never with what credential. */
  private val HOW =
    setOf(
      "timezone", "start", "end", "desiredReplicas", "namespace", "region", "awsRegion", "identityOwner", "cloud", "accountName", "storageAccountName", "blobContainer", "tenantId", "clientId", "subscriptionId",
      "resourceGroupName", "resourceURI", "projectID", "projectId", "account", "username", "userName", "database", "dbName", "databaseName", "databaseIndex", "port", "sslmode", "scheme", "protocol", "vhostName",
      "authMode", "authModes", "sasl", "saslTokenProvider", "tls", "enableTLS", "unsafeSsl", "useHttps", "timeout", "mode", "operation", "useRegex", "excludeUnacknowledged", "version", "offsetResetPolicy",
      "allowIdleConsumers", "scaleToZeroOnInvalidOffset", "excludePersistentLag", "limitToPartitionsWithLag", "ensureEvenDistributionOfPartitions", "partitionLimitation", "consumer", "sentinelMaster",
      "scaleOnInFlight", "scaleOnDelayed", "containerName", "checkpointStrategy", "metricNamespace", "metricAggregationType", "metricAggregationInterval", "dimensionName", "dimensionValue", "metricStat",
      "metricStatPeriod", "metricCollectionTime", "metricUnit", "minMetricValue", "metricUnavailableValue", "queryAggregator", "age", "ignoreNullValues", "format", "valueLocation", "owner", "org", "repo", "repos",
      "runnerScope", "labels", "applicationID", "installationID", "poolID", "poolName", "parent", "demands",
    )

  /** The fields that hold where a trigger reads: an address alone tells nothing, one with a user or a question may hold a credential. */
  private val WHERE =
    setOf(
      "address", "addresses", "queueURL", "host", "hosts", "endpoint", "endpoints", "serverAddress", "serverURL", "bootstrapServers", "managementEndpoint", "brokerAddress", "prometheusAddress", "metricsURL",
      "natsServerMonitoringEndpoint", "scalerAddress", "adminURL", "organizationURL", "githubApiURL", "awsEndpoint",
    )

  /** A number or a quantity, or a share. */
  private val FIGURE = Regex("""[+-]?[\d.]+([eE][+-]?\d+)?([numkKMGTPE]i?|%)?""")

  private val ADDRESS = Regex("""([a-z]+://)?[\w.:\[\]-]+(/[\w./%-]*)?""")

  /** How an object scales, and [why] when it does not as asked; [trouble] is a [Reason] once a person should look. */
  data class Standing(val said: Txt?, val why: Txt? = null, val health: PageHealth? = null, val trouble: String? = null, val paused: Boolean = false)

  fun standing(obj: JsonObject, kind: String): Standing {
    val ready = obj.condition("Ready")
    val metrics = obj.condition("HPAActive").takeIf { it.text("status") == "False" }
    val active = obj.condition("Active")
    return when {
      paused(obj, kind) -> Standing(pausedAt(obj, kind)?.let { plural(R.plurals.keda_paused_at, it, it) } ?: txt(R.string.rollout_paused), paused = true)
      ready.text("status") == "False" -> broken(ready, metrics)
      obj.condition("Fallback").isTrue() -> {
        val lost = obj.list("spec", "triggers").mapIndexedNotNull { i, t -> name(t).takeIf { failures(obj, i) > 0 } }.distinct()
        Standing(txt(R.string.keda_fallback), lost.takeIf { it.isNotEmpty() }?.let { txt(R.string.keda_fallback_why, it.joinToString()) }, PageHealth.WARN, Reason.DEGRADED)
      }
      metrics != null -> Standing(txt(R.string.keda_metrics_unread), said(metrics), PageHealth.WARN)
      ready.text("reason") == "PartialTriggerError" -> Standing(txt(R.string.keda_some_unread), txt(R.string.keda_unread_why), PageHealth.WARN)
      active.isTrue() -> Standing(txt(R.string.keda_active))
      active.text("reason") == "ScalerCooldown" -> Standing(txt(R.string.keda_cooling))
      active.text("status") == "False" -> Standing(txt(R.string.keda_rest))
      ready.isTrue() -> Standing(txt(R.string.state_ready))
      else -> Standing(null)
    }
  }

  /** One that is not [ready]. When its autoscaler says so too ([metrics]), the item of that one tells it. */
  private fun broken(ready: JsonElement?, metrics: JsonElement?): Standing =
    when (ready.text("reason")) {
      "TriggerError" -> Standing(txt(R.string.keda_unread), metrics?.let(::said) ?: txt(R.string.keda_unread_why), PageHealth.WARN, Reason.UNREAD.takeIf { metrics == null })
      in OF_AUTOSCALER -> Standing(txt(R.string.keda_metrics_unread), said(ready), PageHealth.WARN)
      "KEDAJobCreateFailed" -> Standing(txt(R.string.keda_no_job), said(ready), PageHealth.FAIL, Reason.FAILING)
      else -> Standing(txt(R.string.hpa_cannot_scale), said(ready), PageHealth.WARN, Reason.CANNOT_SCALE)
    }

  private fun said(condition: JsonElement?): Txt? =
    (condition.text("message")?.removePrefix(NOT_SCALING)?.ifEmpty { null }?.let(SaidAddresses::toHost) ?: condition.text("reason")?.ifEmpty { null })?.let(::raw)

  private fun on(obj: JsonObject, annotation: String): Boolean = obj.text("metadata", "annotations", annotation)?.let { it !in FALSE } ?: false

  /** Whether a person stopped [obj]: its annotations ask for it before its conditions say so. */
  fun paused(obj: JsonObject, kind: String): Boolean = on(obj, PAUSED) || (kind == OBJECT && obj.text("metadata", "annotations", PAUSED_AT) != null)

  /** How many replicas a paused [obj] is held at; null when it stays at what it had. */
  private fun pausedAt(obj: JsonObject, kind: String): Int? = if (kind == OBJECT) obj.text("metadata", "annotations", PAUSED_AT)?.toIntOrNull() else null

  /** The workload [obj] scales, in its namespace; null when its spec names none. */
  fun target(obj: JsonObject): Ref? {
    val to = obj.at("spec", "scaleTargetRef")
    val name = to.text("name")?.ifEmpty { null } ?: return null
    val kind = to.text("kind")?.ifEmpty { null } ?: "Deployment"
    val group = (to.text("apiVersion")?.ifEmpty { null } ?: "apps/v1").substringBefore('/', "")
    return Ref(kind, obj.namespace(), name, group.takeUnless { ResourceTypes.forKind(kind)?.group == it })
  }

  /** The name of the autoscaler [obj] made for its workload; null while it has none, as when it is paused. */
  fun autoscaler(obj: JsonObject): String? = obj.text("status", "hpaName")?.ifEmpty { null }?.takeUnless { paused(obj, OBJECT) }

  /** The row of [obj] on the page of the workload it scales, with what [hpa], the autoscaler it made, says there. */
  fun row(obj: JsonObject, hpa: JsonObject? = null): Entry {
    val at = standing(obj, OBJECT)
    val name = obj.text("metadata", "name").orEmpty()
    val sets = hpa?.let { Autoscalers.state(it) }
    val stopped = sets != null && sets.trouble && !sets.held
    // An autoscaler that stops says why; KEDA says that it does, unless it has a trouble of its own.
    val told = if (stopped && at.trouble == null) listOf(sets.line) else listOfNotNull(at.said, sets?.line?.takeUnless { stopped || sets.off })
    val look = at.health != null || sets?.trouble == true
    return Entry(
      name,
      if (told.isEmpty()) raw(OBJECT) else txt(R.string.guard_row, raw(OBJECT), told.joined(" · ")),
      ok = true.takeIf { !look && !at.paused },
      target = Ref(OBJECT, obj.namespace(), name, GROUP),
      look = look,
    )
  }

  /** What scales a workload: its triggers, how far they take it, and what holds when they cannot be read. */
  fun scaledObject(obj: JsonObject, now: Instant): KindPage {
    val at = standing(obj, OBJECT)
    val spec = obj.at("spec")
    val min = spec.int("minReplicaCount") ?: 0
    val rest = spec.int("idleReplicaCount") ?: 0.takeIf { min == 0 }
    val cached = spec.list("triggers").any { it.text("useCachedMetrics") == "true" }
    return KindPage(
      listOf(stat("$min", R.string.stat_min), stat("${spec.int("maxReplicaCount") ?: MAX}", R.string.stat_max)),
      listOfNotNull(
        rest?.let { row(R.string.label_keda_rest, txt(R.string.keda_after, replicas(it), lasting(spec.int("cooldownPeriod") ?: COOLDOWN))) },
        polled(spec).takeIf { rest != null || cached },
        spec.at("fallback")?.let(::fallback)?.let { row(R.string.label_keda_fallback, it) },
        row(R.string.label_keda_held, txt(R.string.keda_not_down)).takeIf { on(obj, NOT_DOWN) },
        row(R.string.label_keda_held, txt(R.string.keda_not_up)).takeIf { on(obj, NOT_UP) },
        row(R.string.label_keda_activation, txt(R.string.keda_forced)).takeIf { on(obj, FORCED) },
        lastActive(obj, now),
      ),
      txt(R.string.list_keda_triggers),
      triggers(obj, at),
      headline = at.said,
      problem = at.why,
      links = listOfNotNull(target(obj)?.let { raw(it.kind.lowercase()) to it }, autoscaler(obj)?.let { txt(R.string.guard_autoscaler) to Ref("HorizontalPodAutoscaler", obj.namespace(), it) }) + authentications(obj),
      health = at.health,
      stopped = txt(R.string.rollout_paused).takeIf { at.paused },
    )
  }

  /** What starts Jobs: its triggers, and how many it may run at once. */
  fun scaledJob(obj: JsonObject, now: Instant, jobs: EntryList? = null, running: Int? = null): KindPage {
    val at = standing(obj, JOB)
    val spec = obj.at("spec")
    return KindPage(
      listOfNotNull(running?.let { stat("$it", R.string.stat_running) }, spec.int("minReplicaCount")?.takeIf { it > 0 }?.let { stat("$it", R.string.stat_min) }, stat("${spec.int("maxReplicaCount") ?: MAX}", R.string.stat_max)),
      listOfNotNull(polled(spec), lastActive(obj, now)),
      txt(R.string.list_keda_triggers),
      triggers(obj, at),
      headline = at.said,
      problem = at.why,
      links = authentications(obj),
      lists = listOfNotNull(jobs),
      health = at.health,
      details = listOfNotNull(row(R.string.label_keda_change, txt(R.string.keda_change_deletes)).takeUnless { gradual(spec) }),
      stopped = txt(R.string.rollout_paused).takeIf { at.paused },
    )
  }

  /** Whether a change of [spec] leaves the Jobs that run: KEDA deletes those of the earlier version otherwise. */
  fun gradual(spec: JsonElement?): Boolean = (spec.text("rolloutStrategy")?.ifEmpty { null } ?: spec.text("rollout", "strategy")) == "gradual"

  private fun polled(spec: JsonElement?): Pair<Txt, Txt> = row(R.string.label_keda_polled, txt(R.string.intg_every, lasting(spec.int("pollingInterval") ?: POLLED)))

  private fun lastActive(obj: JsonObject, now: Instant): Pair<Txt, Txt>? = time(obj.at("status", "lastActiveTime"))?.let { row(R.string.label_keda_last, ObjectFacts.moment(it, now)) }

  private fun replicas(count: Int): Txt = plural(R.plurals.hpa_steady, count, count)

  /** [seconds] in the largest unit that says them whole. */
  private fun lasting(seconds: Int): String =
    when {
      seconds >= 3600 && seconds % 3600 == 0 -> "${seconds / 3600} h"
      seconds >= 60 && seconds % 60 == 0 -> "${seconds / 60} min"
      else -> "$seconds s"
    }

  /** How many replicas [rule] asks for once a trigger failed too often in a row; null for one that does not say after how many times. */
  private fun fallback(rule: JsonElement): Txt? {
    val after = rule.int("failureThreshold") ?: return null
    val count = rule.int("replicas") ?: 0
    val asks =
      when (rule.text("behavior")) {
        "currentReplicas" -> txt(R.string.keda_fallback_stays)
        "currentReplicasIfHigher" -> txt(R.string.keda_fallback_least, count)
        "currentReplicasIfLower" -> txt(R.string.keda_fallback_most, count)
        "scalingModifiers" -> txt(R.string.keda_fallback_formula)
        else -> replicas(count)
      }
    return listOf(asks, plural(R.plurals.keda_fallback_after, after, after)).joined(" · ")
  }

  private fun name(trigger: JsonElement): String = trigger.text("name")?.ifEmpty { null } ?: trigger.text("type").orEmpty()

  /** What [obj] holds under [field] for its trigger [index]: KEDA names each metric after the place of its trigger, `s0-rabbitmq-orders`. */
  private fun ofTrigger(obj: JsonObject, field: String, index: Int): JsonElement? = (obj.at("status", field) as? JsonObject)?.entries?.firstOrNull { it.key.startsWith("s$index-") }?.value

  /** How many times in a row the trigger [index] could not be read, which KEDA counts for an object with a fallback. */
  private fun failures(obj: JsonObject, index: Int): Int = ofTrigger(obj, "health", index).int("numberOfFailures") ?: 0

  /** A row per trigger: what it looks at, its target, and whether it asks for replicas now, which nothing tells while [at] is paused. */
  private fun triggers(obj: JsonObject, at: Standing): List<Entry> {
    val told = obj.list("spec", "triggers")
    val fails = told.indices.any { failures(obj, it) > 0 } && !at.paused
    val answers = !at.paused && obj.condition("Ready").isTrue()
    return told.mapIndexedNotNull { i, trigger ->
      val type = trigger.text("type") ?: return@mapIndexedNotNull null
      val of = plain(trigger)
      val lost = failures(obj, i).takeIf { it > 0 && fails }
      val active = ofTrigger(obj, "triggersActivity", i).text("isActive")
      val state =
        when {
          lost != null -> plural(R.plurals.keda_failures, lost, lost)
          active == "true" && !at.paused -> txt(R.string.keda_trigger_active)
          active == "false" && answers -> txt(R.string.keda_trigger_rest)
          else -> null
        }
      val cron = type == "cron"
      val figure = of.entries.firstOrNull { it.key in TARGETS }?.value.text()
      val looksAt = of.filterKeys { it in LOOKS_AT }.mapNotNull { (key, value) -> value.text()?.ifEmpty { null }?.let { if (key == "queueURL") it.substringAfterLast('/') else it } }.distinct()
      val detail =
        listOfNotNull(
          state,
          raw(type).takeIf { name(trigger) != type },
          looksAt.takeIf { it.isNotEmpty() }?.let { raw(it.joinToString(" · ")) },
          if (cron) of.int("desiredReplicas")?.let(::replicas) else figure?.let { txt(R.string.keda_target, if (trigger.text("metricType") == "Utilization") "$it%" else it) },
        )
      Entry(
        name(trigger),
        detail.takeIf { it.isNotEmpty() }?.joined(" · "),
        ok = if (fails) lost == null else null,
        facts = if (cron) listOfNotNull(hour(of, "start")?.let { row(R.string.label_keda_from, it) }, hour(of, "end")?.let { row(R.string.label_keda_until, it) }) else emptyList(),
        more = folded(of),
        look = lost != null,
      )
    }
  }

  /**
   * The paths of the fields of the triggers of [obj] that may hold a credential: all but those
   * known to hold none, as a scaler outside KEDA has fields of its own.
   */
  fun credentials(obj: JsonObject): List<List<String>> =
    obj.list("spec", "triggers").flatMapIndexed { i, trigger ->
      (trigger.at("metadata") as? JsonObject).orEmpty().filter { (key, value) -> !value.text().isNullOrEmpty() && !harmless(key, value.text().orEmpty()) }.keys.map { listOf("spec", "triggers", "$i", "metadata", it) }
    }

  /** The fields of [trigger] that are shown: none that [credentials] tells of. */
  private fun plain(trigger: JsonElement?): JsonObject = JsonObject((trigger.at("metadata") as? JsonObject).orEmpty().filter { (key, value) -> harmless(key, value.text().orEmpty()) })

  /** A field that ends in `FromEnv` holds the name of a variable of the workload. */
  private fun harmless(key: String, value: String): Boolean =
    when {
      key.endsWith("FromEnv") || key.endsWith("FromEnvFile") -> true
      key in TARGETS || key.startsWith("activation") -> FIGURE.matches(value)
      key in WHERE -> value.split(',').all { ADDRESS.matches(it.trim()) }
      else -> key in LOOKS_AT || key in QUERIES || key in HOW
    }

  private fun hour(of: JsonObject?, key: String): Txt? = of.text(key)?.let { CronSchedule.words(it, of.text("timezone")) ?: listOfNotNull(raw(it), of.text("timezone")?.let(::raw)).joined(" · ") }

  /** The query of a trigger, and the figure it has to pass before the first replica starts. */
  private fun folded(of: JsonObject): List<Pair<Txt, Txt>> =
    listOfNotNull(
      of.entries.firstOrNull { it.key in QUERIES }?.value.text()?.let { row(R.string.label_keda_query, it) },
      of.entries.firstOrNull { it.key.startsWith("activation") }?.value.text()?.takeIf { it != "0" }?.let { row(R.string.label_keda_wakes, it) },
    )

  /** Where the triggers of [obj] read their credentials, each object once. */
  private fun authentications(obj: JsonObject): List<Pair<Txt, Ref>> =
    obj
      .list("spec", "triggers")
      .mapNotNull { trigger ->
        val ref = trigger.at("authenticationRef")
        val name = ref.text("name")?.ifEmpty { null } ?: return@mapNotNull null
        val kind = ref.text("kind")?.ifEmpty { null } ?: AUTH
        Ref(kind, obj.namespace().takeIf { kind == AUTH }, name, GROUP)
      }
      .distinct()
      .map { txt(R.string.link_keda_auth) to it }

  /**
   * Where a trigger reads what it signs in with: a row per parameter, never a value. What a
   * ClusterTriggerAuthentication names is in the namespace KEDA was given for it, which the object does not say.
   */
  fun authentication(obj: JsonObject): KindPage {
    val ns = obj.namespace()
    fun named(kind: String, name: String) = if (ns == null) null else Ref(kind, ns, name)
    fun each(field: String, entry: (JsonElement, String) -> Entry) = obj.list("spec", field).mapNotNull { e -> e.text("parameter")?.let { entry(e, it) } }
    fun keyed(kind: String) = { e: JsonElement, parameter: String ->
      val name = e.text("name").orEmpty()
      Entry(parameter, listOfNotNull(txt(R.string.owner_object, kind, name), e.text("key")?.let(::raw)).joined(" · "), target = named(kind, name))
    }
    fun stored(field: String, store: String, vararg keys: String) =
      obj.list("spec", field, "secrets").mapNotNull { e -> e.text("parameter")?.let { p -> Entry(p, (listOf(raw(store)) + keys.mapNotNull { k -> e.text(k)?.ifEmpty { null }?.let(::raw) }).joined(" · ")) } }
    val parameters =
      each("secretTargetRef", keyed("Secret")) +
        each("configMapTargetRef", keyed("ConfigMap")) +
        each("env") { e, parameter -> Entry(parameter, listOfNotNull(txt(R.string.keda_variable, e.text("name").orEmpty()), e.text("containerName")?.ifEmpty { null }?.let { txt(R.string.hpa_metric_container, it) }).joined(" · ")) } +
        each("boundServiceAccountToken") { e, parameter -> e.text("serviceAccountName").orEmpty().let { Entry(parameter, txt(R.string.keda_token_of, it), target = named("ServiceAccount", it)) } } +
        stored("hashiCorpVault", "HashiCorp Vault", "path", "key") +
        stored("azureKeyVault", "Azure Key Vault", "name") +
        stored("gcpSecretManager", "GCP Secret Manager", "id") +
        stored("awsSecretManager", "AWS Secrets Manager", "name", "secretKey")
    return KindPage(
      rows =
        listOfNotNull(
          obj.text("spec", "podIdentity", "provider")?.takeIf { it != "none" }?.let { row(R.string.label_keda_identity, it) },
          obj.text("spec", "hashiCorpVault", "address")?.let { row(R.string.label_keda_vault, it) },
        ),
      listTitle = txt(R.string.label_parameters).takeIf { parameters.isNotEmpty() },
      entries = parameters,
      lists = listOfNotNull(users(obj, ns)),
    )
  }

  /** The line of [obj], a TriggerAuthentication, among what needs the [secret] of its namespace: the parameters it reads there; null when it reads none. */
  fun reads(obj: JsonObject, secret: String): Entry? {
    val parameters = (obj.list("spec", "secretTargetRef").filter { it.text("name") == secret }.mapNotNull { it.text("parameter") } + filled(obj.at("spec"), secret)).ifEmpty { return null }
    val name = obj.text("metadata", "name").orEmpty()
    return Entry(name, raw("$AUTH · ${parameters.distinct().joinToString()}"), target = Ref(AUTH, obj.namespace(), name, GROUP))
  }

  /** The fields under [value] filled from a key of [secret]: what KEDA signs in to a vault or an identity provider with. */
  private fun filled(value: JsonElement?, secret: String): List<String> =
    when (value) {
      is JsonObject -> value.flatMap { (key, inner) -> if (inner.text("valueFrom", "secretKeyRef", "name") == secret) listOf(key) else filled(inner, secret) }
      is JsonArray -> value.flatMap { filled(it, secret) }
      else -> emptyList()
    }

  /** What is said of the delete of [obj], a ScaledObject whose workload has [now] replicas, null when that could not be read. */
  fun deleted(obj: JsonObject, now: Int?): ModuleDelete {
    val back = obj.at("status").int("originalReplicaCount").takeIf { obj.text("spec", "advanced", "restoreToOriginalReplicaCount") == "true" && obj.at("status", "scaleTargetGVKR") is JsonObject }
    return when {
      back != null -> txt(R.string.delete_keda_back, replicas(back)).let { if (back == 0) ModuleDelete(warning = it) else ModuleDelete(note = it) }
      now == null -> ModuleDelete(note = txt(R.string.delete_keda_unread))
      now == 0 -> ModuleDelete(warning = txt(R.string.delete_keda_none))
      else -> ModuleDelete(note = txt(R.string.delete_keda_stays, replicas(now)))
    }
  }

  /** The objects KEDA says read [obj]; null when it names none. Those of a ClusterTriggerAuthentication come without their namespace. */
  private fun users(obj: JsonObject, namespace: String?): EntryList? {
    fun of(kind: String, field: String) =
      obj.text("status", field).orEmpty().split(',').filter { it.isNotBlank() }.map { name -> Entry(name.trim(), raw(kind), target = namespace?.let { Ref(kind, it, name.trim(), GROUP) }) }
    return (of(OBJECT, "scaledobjects") + of(JOB, "scaledjobs")).takeIf { it.isNotEmpty() }?.let { EntryList("users", txt(R.string.list_used_by), it) }
  }
}
