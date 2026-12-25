package casa.nerds.lookout.kube

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.page.KeyValue
import casa.nerds.lookout.page.Packing
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.clockOf
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import java.util.Base64
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A big number of a kind page, like the tiles of Now: amber when it asks for a look ([warn]), red when it tells of what [failed]. */
data class Stat(val value: Txt, val label: Txt, val warn: Boolean = false, val failed: Boolean = false)

/** A [Stat] whose value is the cluster's own words or a number. */
fun stat(value: String, @StringRes label: Int, warn: Boolean = false) = Stat(raw(value), txt(label), warn)

fun stat(value: Txt, @StringRes label: Int, warn: Boolean = false) = Stat(value, txt(label), warn)

/** A tile that counts: [label] follows [count], "1 backend", "2 backends". It shows [value] when there is more to say than the count ("1/3"). */
fun countStat(count: Number, @PluralsRes label: Int, warn: Boolean = false, value: String = "$count") = Stat(raw(value), plural(label, count.toInt()), warn)

/** How many failed, as [failedStat], with a [label] that follows [count]. */
fun failedCountStat(count: Int, @PluralsRes label: Int) = Stat(raw("$count"), plural(label, count), failed = count > 0)

/** How many failed: red from the first one, as the glyph of each in the rows under it. */
fun failedStat(count: Int, @StringRes label: Int) = Stat(raw("$count"), txt(label), failed = count > 0)

/** A label of Lookout's over a value the cluster gave. */
fun row(@StringRes label: Int, value: String): Pair<Txt, Txt> = txt(label) to raw(value)

fun row(@StringRes label: Int, value: Txt): Pair<Txt, Txt> = txt(label) to value

/** When a run began; null for one whose [end] is told beside it in the same words, as of a run of a few seconds. */
fun startedRow(start: Instant?, end: Instant?, now: Instant): Pair<Txt, Txt>? =
  start?.let { ObjectFacts.moment(it, now) }?.takeIf { it != end?.let { e -> ObjectFacts.moment(e, now) } }?.let { row(R.string.label_started, it) }

/** An object another one points at, to open it. [group] tells kinds of the same name apart (null for built-in kinds). */
data class Ref(val kind: String, val namespace: String?, val name: String, val group: String? = null)

/**
 * One line of a kind's own list: a container, a group of rules, a job. [lines] is a block under
 * the title (the rules of a group); [facts] are label and value rows under it; [more] are rows
 * folded until asked for. [url] is the address a browser opens for it. [search] is a query of
 * Search that lists what the line counts (the Deployments of a namespace), opened on a tap.
 * [look] marks it amber: it answers and needs a look (an autoscaler held at its maximum, a VPA an HPA fights).
 * [image] is the image a container runs, as its spec writes it: it folds first under the row, with the copies of an image.
 */
data class Entry(
  val title: String,
  val detail: Txt? = null,
  val ok: Boolean? = null,
  val target: Ref? = null,
  val lines: Txt? = null,
  val facts: List<Pair<Txt, Txt>> = emptyList(),
  val more: List<Pair<Txt, Txt>> = emptyList(),
  val url: String? = null,
  val search: String? = null,
  val look: Boolean = false,
  val image: String? = null,
)

/**
 * A list of a kind's page under its own title, after the first one: the routes of a Gateway,
 * what a monitor selects, its targets, the incoming rules of a network policy. [empty] is said
 * when it has no entry; [search] lists the same objects in Search for "See all", where Search
 * can name them. [unread] are the kinds that belong in it and could not be read. [problem] is what
 * is wrong with the object of the page by what was read for the list: the head of the page says it,
 * for the lists a module adds to the page of an object that is not its own.
 */
data class EntryList(
  val key: String,
  val title: Txt,
  val entries: List<Entry>,
  val empty: Txt? = null,
  val search: String? = null,
  val unread: List<String> = emptyList(),
  val problem: Txt? = null,
)

/** What a tap on the row of an entry does: open the object it names, unfold what it has more to tell, or nothing. */
enum class RowTap {
  OPEN,
  UNFOLD,
  NONE,
}

/** An entry naming an object or a search opens it, also when it has more to tell; one with more and nowhere to go unfolds. */
val Entry.tap: RowTap
  get() =
    when {
      target != null || search != null -> RowTap.OPEN
      more.isNotEmpty() || image != null -> RowTap.UNFOLD
      else -> RowTap.NONE
    }

/**
 * The designed top of an object's overview: what matters for its kind, read from its JSON.
 * [headline] and [problem] are the state in a few words and what is wrong with it, when the page
 * works them out itself; [links] are the objects it points at, each with the label of its chip.
 * [urls] holds, for the value of a row that is a published host, the address a browser opens.
 * A kind that holds keys and values (a ConfigMap, a Secret) lists them in [values], under
 * [listTitle]. [lists] come after [entries], each under its own title. [health] is the state of
 * the headline when the page tells it (amber: it answers but asks for a look); without it a
 * problem marks the headline broken. [search] lists the entries in Search
 * past the cap where the kind's key cannot say how, and [empty] is said under [listTitle] when
 * there is no entry; [failed] is told there instead, or under the entries there are, when what
 * they are read from could not all be read, so a failed read never shows as an empty list. [limits] are the caps of the object against what it uses (a NodePool's),
 * as bars. [phaseTold] says the headline words `status.phase` in its own way, so
 * the page's details leave the phase out. [details] are rows of that section, before the ones
 * every object has: facts of the kind that say nothing of its state. [pods] run the
 * object, listed as those of a workload; [podsRefused] is why these, or the pods the page
 * compares its object with, are not known. [holds] is what a namespace holds, by kind. [plain] is
 * the page of a kind Lookout has none for, which lists its fields as they come ([PlainFields]).
 * [next] is what can be made from the object. [stopped] is the word for an object stopped on
 * purpose (suspended, paused, hibernated): neither healthy nor under way. [found] is what Lookout
 * made out of [problem], in its own words.
 */
data class KindPage(
  val stats: List<Stat> = emptyList(),
  val rows: List<Pair<Txt, Txt>> = emptyList(),
  val listTitle: Txt? = null,
  val entries: List<Entry> = emptyList(),
  val headline: Txt? = null,
  val problem: Txt? = null,
  val links: List<Pair<Txt, Ref>> = emptyList(),
  val urls: Map<Txt, String> = emptyMap(),
  val values: List<KeyValue> = emptyList(),
  val lists: List<EntryList> = emptyList(),
  val health: PageHealth? = null,
  val search: String? = null,
  val empty: Txt? = null,
  val failed: ReadFailure? = null,
  val limits: List<QuotaUse> = emptyList(),
  val phaseTold: Boolean = false,
  val details: List<Pair<Txt, Txt>> = emptyList(),
  val pods: List<KubePod>? = null,
  val podsRefused: ReadFailure? = null,
  val holds: List<HeldKind> = emptyList(),
  val plain: Boolean = false,
  val next: Drafted? = null,
  val stopped: Txt? = null,
  val found: Txt? = null,
) {
  /**
   * This page without the rows one of its [links] says already: the same label, as [say] words it,
   * over the same name. A row that says the kind too (`ClusterIssuer/letsencrypt`) leaves it to the
   * chip, as its label.
   */
  fun withoutLinked(say: (Txt) -> String): KindPage {
    fun said(label: Txt) = say(label).lowercase()
    val told = rows.mapNotNullTo(HashSet()) { (label, value) -> (value as? Txt.Raw)?.let { said(label) to it.value } }
    val linked = links.flatMapTo(HashSet()) { (label, ref) -> said(label).let { listOf(it to ref.name, it to "${ref.kind}/${ref.name}") } }
    return copy(
      rows = rows.filterNot { (label, value) -> value is Txt.Raw && said(label) to value.value in linked },
      links = links.map { (label, ref) -> (if (said(label) to "${ref.kind}/${ref.name}" in told) raw(ref.kind.lowercase()) else label) to ref },
    )
  }
}

object KindPages {

  /**
   * Deployment, StatefulSet, DaemonSet: the revision it is at, which the [holders] date, what it
   * changed while that is new, and the containers. How many pods are ready is the headline of the page and how far a rollout is its own
   * block, so neither is a tile. How it rolls out is a detail, unless it holds pods back on the
   * revision before: a partition, or pods updated once deleted.
   */
  fun workload(obj: JsonObject, kind: String, holders: List<JsonObject> = emptyList(), now: Instant = Instant.now()): KindPage {
    val status = obj.at("status")
    val spec = obj.at("spec")
    val strategy = (spec?.at(if (kind == "Deployment") "strategy" else "updateStrategy")) as? JsonObject
    val type = strategy?.at("type")?.text() ?: "RollingUpdate"
    val rolling = strategy?.at("rollingUpdate")
    val how =
      listOfNotNull(
        raw(type),
        rolling?.at("maxSurge")?.text()?.let { txt(R.string.page_max_surge, it) },
        rolling?.at("maxUnavailable")?.text()?.let { txt(R.string.page_max_unavailable, it) },
        rolling?.at("partition")?.text()?.takeIf { it != "0" }?.let { txt(R.string.page_partition, it) },
        spec.int("minReadySeconds").takeIf { it > 0 }?.let { txt(R.string.page_min_ready, ObjectFacts.age(Duration.ofSeconds(it.toLong()))) },
      ).joined(" · ")
    val (updated, want) =
      if (kind == "DaemonSet") status.int("updatedNumberScheduled") to status.int("desiredNumberScheduled") else status.int("updatedReplicas") to spec.int("replicas", 1)
    val partitioned = rolling?.at("partition")?.text().let { it != null && it != "0" }
    val holds = kind != "Deployment" && updated < want && (type == "OnDelete" || partitioned)
    val revision = Revisions.current(kind, obj, holders)
    // What a release changed is asked while it is new, or while it does not end.
    val fresh = revision?.came?.isAfter(now.minus(Revisions.NEW_FOR)) == true || Rollouts.of(kind, obj, holders).let { it != null && it.told != RolloutPhase.COMPLETE }
    val changed = if (fresh) Revisions.brought(kind, obj, holders)?.ifEmpty { null } else null
    val rows =
      listOfNotNull(
        if (holds) row(R.string.label_strategy, listOf(how, txt(R.string.rollout_updated, updated, want)).joined(" · ")) else null,
        revision?.let { r -> row(R.string.label_revision, listOfNotNull(raw("${r.number}"), r.came?.let { ObjectFacts.ago(it, now) }, r.by?.let { txt(R.string.revision_by, it) }).joined(" · ")) },
        changed?.let { row(R.string.label_revision_changed, Revisions.told(it)) },
      )
    val template = spec?.at("template")
    val details = listOfNotNull(if (holds) null else row(R.string.label_strategy, how), spec?.at("serviceName")?.text()?.let { row(R.string.label_service, it) }) + placement(template)
    return KindPage(rows = rows, listTitle = txt(R.string.list_containers), entries = containers(template?.at("spec")), details = details)
  }

  /**
   * A ReplicaSet: the revision of its Deployment it holds, and the containers.
   * It rolls nothing out, so it has no strategy nor pods up to date; how many are ready is the headline.
   */
  fun replicaSet(obj: JsonObject): KindPage {
    val rows = listOfNotNull(obj.at("metadata", "annotations", "deployment.kubernetes.io/revision")?.text()?.let { row(R.string.label_revision, it) })
    val template = obj.at("spec", "template")
    return KindPage(rows = rows, listTitle = txt(R.string.list_containers), entries = containers(template?.at("spec")), details = placement(template))
  }

  /** The nodes the pods of a [template] may run on and the rules they keep to among them, when it does not leave that to the scheduler, then what they share with their machine and how long they have to stop. */
  private fun placement(template: JsonElement?): List<Pair<Txt, Txt>> {
    val rules = PodPlacement.rules(template)
    return listOfNotNull(
      NodeFit.asked(template?.at("spec"))?.let { row(R.string.label_only_on, it) },
      if (rules.isEmpty()) null else row(R.string.label_placement, rules.joined(" · ")),
    ) + PodNetwork.rows(template?.at("spec")) + listOfNotNull(ContainerHooks.timeToStop(template?.at("spec")))
  }

  /**
   * A Node as the page of its machine shows it: what it is and what it offers in the rows, its
   * taints as the list. The rest is told elsewhere on that page and left out here: whether it is
   * ready is the headline, the name and the first internal address are the header, and the line
   * under the headline tells how it was installed ([NodeOrigin]): its system, and the kubelet's
   * version for a node not on Talos.
   */
  fun node(obj: JsonObject): KindPage {
    val capacity = obj.at("status", "capacity")
    val alloc = obj.at("status", "allocatable")
    val info = obj.at("status", "nodeInfo")
    val name = obj.at("metadata", "name")?.text()
    val labels = (obj.at("metadata", "labels") as? JsonObject).orEmpty()
    val annotations = (obj.at("metadata", "annotations") as? JsonObject).orEmpty()
    fun texts(o: Map<String, JsonElement>) = o.mapValues { it.value.text().orEmpty() }
    val origin = NodeOrigin.of(info?.at("kubeletVersion")?.text().orEmpty(), info?.at("osImage")?.text().orEmpty(), obj.at("spec", "providerID")?.text().orEmpty(), texts(labels), texts(annotations))
    val roles = labels.keys.filter { it.startsWith("node-role.kubernetes.io/") }.map { raw(it.substringAfter('/')) }.ifEmpty { listOf(txt(R.string.page_role_worker)) }
    val addresses = (obj.at("status", "addresses") as? JsonArray).orEmpty().mapNotNull { a -> a.at("type")?.text()?.let { it to a.at("address")?.text().orEmpty() } }
    val header = addresses.firstOrNull { it.first == "InternalIP" }
    val taints = (obj.at("spec", "taints") as? JsonArray).orEmpty().map { t -> "${t.at("key")?.text()}${t.at("value")?.text()?.let { "=$it" }.orEmpty()}:${t.at("effect")?.text()}" }
    // What the machine has, then what is left of it for pods when the two read differently.
    fun offered(key: String, label: Int, show: (String) -> Txt): Pair<Txt, Txt>? {
      val has = show(capacity?.at(key)?.text() ?: return null)
      val forPods = alloc?.at(key)?.text()?.let(show)
      return row(label, if (forPods == null || forPods == has) has else txt(R.string.page_allocatable, has, forPods))
    }
    val rows =
      listOfNotNull(
        row(R.string.label_roles, roles.joined(", ")),
        labels["topology.kubernetes.io/zone"]?.text()?.let { row(R.string.label_zone, it) },
      ) + addresses.filter { it !== header && it.second != name }.map { (type, address) -> raw(type) to raw(address) } +
        listOfNotNull(
          info?.at("kubeletVersion")?.text()?.takeUnless { origin.tellsKubelet }?.let { row(R.string.label_kubelet, it) },
          info?.at("containerRuntimeVersion")?.text()?.let { row(R.string.label_runtime, it) },
          info?.at("kernelVersion")?.text()?.let { row(R.string.label_kernel, it) },
          info?.at("architecture")?.text()?.let { row(R.string.label_architecture, it) },
          offered("ephemeral-storage", R.string.label_ephemeral_storage) { raw(bytes(it)) },
        )
    return KindPage(rows = rows, listTitle = txt(R.string.label_taints), entries = taints.map { Entry(it) })
  }

  /** A PersistentVolumeClaim, and the pods of its namespace that mount it: null when the credentials may not list them. */
  fun pvc(obj: JsonObject, mountedBy: List<String>?, named: NamedBy.Found? = null): KindPage {
    val phase = obj.at("status", "phase")?.text() ?: "Unknown"
    // Null for the default class, empty for a volume made by hand.
    val storageClass = obj.at("spec", "storageClassName")?.text()
    val capacity = obj.at("status", "capacity", "storage")?.text()
    val stats =
      listOfNotNull(
        stat(phase, R.string.stat_status, phase != "Bound"),
        capacity?.let { stat(it, R.string.stat_capacity) },
        // The pods that mount it are listed under the tiles.
        mountedBy?.takeIf { it.isEmpty() }?.let { countStat(0, R.plurals.stat_pods_mount_it) },
      )
    val rows =
      listOfNotNull(
        obj.at("spec", "resources", "requests", "storage")?.text()?.takeIf { it != capacity }?.let { row(R.string.label_requested, it) },
        if (storageClass.isNullOrEmpty()) row(R.string.label_storage_class, txt(if (storageClass == null) R.string.page_default_class else R.string.word_none)) else null,
        (obj.at("spec", "accessModes") as? JsonArray)?.mapNotNull { it.text() }?.let { row(R.string.label_access, it.joinToString()) },
        obj.at("spec", "volumeMode")?.text()?.let { row(R.string.label_volume_mode, it) },
        classChange(obj)?.let { row(R.string.label_attributes_class, it) },
      )
    val ns = obj.at("metadata", "namespace")?.text()
    val links =
      listOfNotNull(
        storageClass?.ifEmpty { null }?.let { txt(R.string.link_class) to Ref("StorageClass", null, it, "storage.k8s.io") },
        obj.at("spec", "volumeName")?.text()?.ifEmpty { null }?.let { txt(R.string.link_volume) to Ref("PersistentVolume", null, it) },
        (obj.at("status", "currentVolumeAttributesClassName") ?: obj.at("spec", "volumeAttributesClassName"))?.text()?.ifEmpty { null }?.let { txt(R.string.link_attributes_class) to Ref("VolumeAttributesClass", null, it, "storage.k8s.io") },
      )
    if (named != null && mountedBy.isNullOrEmpty())
      return KindPage(stats, rows, txt(R.string.list_named_by), named.entries, links = links, empty = txt(R.string.claim_nobody_named).takeIf { named.nobody && obj.list("metadata", "ownerReferences").isEmpty() })
    return KindPage(stats, rows, txt(R.string.list_mounted_by), mountedBy.orEmpty().map { Entry(it, target = Ref("Pod", ns, it)) }, links = links)
  }

  /** The VolumeAttributesClass a [claim] asks for in place of the one its volume has, and how far that is; null while none is asked. */
  private fun classChange(claim: JsonObject): Txt? {
    val asked = claim.at("status", "modifyVolumeStatus", "targetVolumeAttributesClassName")?.text()?.ifEmpty { null } ?: return null
    return when (claim.at("status", "modifyVolumeStatus", "status")?.text()) {
      "InProgress" -> txt(R.string.claim_class_changing, asked)
      "Infeasible" -> txt(R.string.claim_class_refused, asked)
      else -> txt(R.string.claim_class_waits, asked)
    }
  }

  /** A ConfigMap: its keys and their values; a binary value by its size. */
  fun configMap(obj: JsonObject): KindPage {
    val data = (obj.at("data") as? JsonObject).orEmpty().mapValues { it.value.text().orEmpty() }
    val binary = (obj.at("binaryData") as? JsonObject).orEmpty().mapValues { it.value.text().orEmpty() }
    val size = data.values.sumOf { it.toByteArray().size } + binary.values.sumOf { decodedSize(it) }
    val values =
      data.map { (k, v) -> KeyValue(k, v, detail = plural(R.plurals.page_bytes_lines, v.lines().size, v.toByteArray().size, v.lines().size), packing = Packing.ofBase64(v)?.let { Packing(it, base64 = true) }).unpackable(v) } +
        binary.map { (k, b64) ->
          val format = Packing.ofBase64(b64)
          KeyValue(k, null, detail = format?.let { txt(R.string.page_packed_bytes, it, decodedSize(b64)) } ?: txt(R.string.page_binary_bytes, decodedSize(b64)), packing = format?.let { Packing(it, base64 = false) }).unpackable(b64)
        }
    return KindPage(listOf(countStat(values.size, R.plurals.stat_keys), stat(bytes(size.toString()), R.string.stat_size)), listTitle = txt(R.string.list_keys), values = values)
  }

  /** A Secret: type and keys with their sizes; each value hidden until asked for. One that holds a server's certificate says its names and its end. */
  fun secret(obj: JsonObject, now: Instant = Instant.now()): KindPage {
    val data = (obj.at("data") as? JsonObject).orEmpty().mapValues { decode(it.value.text().orEmpty()) }
    val type = obj.at("type")?.text() ?: "Opaque"
    val certificate = ServedCertificate.ofSecret(obj)
    val end = certificate?.let { Instant.ofEpochSecond(it.end.expires) }
    val left = certificate?.end?.left(now.epochSecond)
    val over = left == CertificateEnd.Left.Over
    val soon = left is CertificateEnd.Left.Soon
    return KindPage(
      listOfNotNull(
        countStat(data.size, R.plurals.stat_keys),
        stat(type.substringAfterLast('/'), R.string.stat_type),
        end?.takeIf { !over }?.let { stat(ObjectFacts.age(Duration.between(now, it)), R.string.stat_to_expiry, soon) },
      ),
      listOfNotNull(certificate?.names?.takeIf { it.isNotEmpty() }?.let { row(R.string.list_names, it.joinToString()) }, end?.let { row(R.string.label_not_after, clockOf(it, now)) }),
      headline = end?.takeIf { over }?.let { txt(R.string.intg_expired_ago, ObjectFacts.ago(it, now)) } ?: txt(R.string.state_expiring).takeIf { soon },
      health = if (over) PageHealth.FAIL else PageHealth.WARN.takeIf { soon },
      listTitle = txt(R.string.list_keys),
      values = data.map { (k, bytes) -> text(bytes).let { s -> KeyValue(k, s, detail = raw("${bytes.size} B"), hidden = true, packing = Packing.of(bytes, s)).let { v -> if (IntegrationModules.keepsState(type)) v else v.unpackable(s) } } },
    )
  }

  /** This value with the gzip bytes [base64] writes, when that is what it is packed as. */
  private fun KeyValue.unpackable(base64: String): KeyValue = if (packing?.reads == true) copy(gzip = base64) else this

  private fun decode(base64: String): ByteArray = runCatching { Base64.getDecoder().decode(base64) }.getOrDefault(ByteArray(0))

  /** Bytes as text when they are text; binary values (a keystore) are given back as base64. */
  private fun text(bytes: ByteArray): String {
    val s = bytes.decodeToString()
    return if (s.any { it == '\uFFFD' || (it.isISOControl() && it !in "\n\r\t") }) Base64.getEncoder().encodeToString(bytes) else s
  }

  /** A CronJob: schedule, last runs, and its jobs (from [jobs], the Jobs it owns, newest first); [failed] is why some of them were not read. */
  fun cronJob(obj: JsonObject, jobs: List<JsonObject>, now: Instant = Instant.now(), failed: ReadFailure? = null): KindPage {
    val last = obj.at("status", "lastScheduleTime")?.text()?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val ok = obj.at("status", "lastSuccessfulTime")?.text()?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val running = (obj.at("status", "active") as? JsonArray)?.size ?: 0
    val schedule = obj.at("spec", "schedule")?.text().orEmpty()
    val zone = obj.at("spec", "timeZone")?.text()
    val words = CronSchedule.words(schedule, zone)
    val stats =
      listOfNotNull(
        stat(schedule, R.string.stat_schedule).takeIf { words == null },
        stat("$running", R.string.stat_running).takeIf { running > 0 },
        // While a run is under way, the last success is older than the last schedule as it should be.
        last?.let { stat(ObjectFacts.ago(it, now), R.string.stat_last_run, running == 0 && (ok == null || ok.isBefore(it))) },
      )
    val rows =
      listOfNotNull(
        // The words name the time zone.
        if (words != null) row(R.string.label_schedule, listOf(words, raw(schedule)).joined(" · ")) else zone?.let { row(R.string.label_time_zone, it) },
        ok?.let { row(R.string.label_last_success, ObjectFacts.moment(it, now)) },
        obj.at("spec", "concurrencyPolicy")?.text()?.let { row(R.string.label_concurrency, it) },
      )
    val ns = obj.at("metadata", "namespace")?.text()
    return KindPage(stats, rows, if (failed == null) txt(R.string.list_jobs, jobs.size) else txt(R.string.list_jobs_unread), jobs.map { j -> jobEntry(j, ns, now) }, failed = failed, details = placement(obj.at("spec", "jobTemplate", "spec", "template")))
  }

  /** A Job: how its runs went and how long it took. */
  fun job(obj: JsonObject, now: Instant = Instant.now()): KindPage {
    val s = obj.at("status")
    val start = s?.at("startTime")?.text()?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val end = Jobs.finishedAt(obj)
    val stats =
      listOfNotNull(
        stat("${s.int("succeeded")}/${obj.at("spec").int("completions", 1)}", R.string.stat_succeeded),
        failedStat(s.int("failed"), R.string.stat_failed),
        stat("${s.int("active")}", R.string.stat_running).takeIf { end == null },
        start?.let { stat(ObjectFacts.age(Duration.between(it, end ?: now)), if (end != null) R.string.stat_took else R.string.stat_running_for) },
      )
    val rows =
      listOfNotNull(
        Jobs.runBy(obj)?.let { row(R.string.label_job_run_by, it) },
        obj.at("spec", "parallelism")?.text()?.let { row(R.string.label_parallelism, it) },
        JobRules.tries(obj)?.let { row(R.string.label_retries_allowed, it) },
        obj.text("spec", "backoffLimitPerIndex")?.let { row(R.string.label_retries_per_index, it) },
        obj.text("spec", "maxFailedIndexes")?.let { row(R.string.label_failed_indexes_allowed, it) },
        Jobs.failedIndexes(obj)?.let { row(R.string.label_failed_indexes, it) },
        JobRules.onFailure(obj)?.let { row(R.string.label_job_on_failure, it) },
        JobRules.enough(obj)?.let { row(R.string.label_job_enough, it) },
        obj.at("spec", "activeDeadlineSeconds")?.text()?.toLongOrNull()?.let { row(R.string.label_time_limit, ObjectFacts.age(Duration.ofSeconds(it))) },
        startedRow(start, end, now),
        end?.let { row(R.string.label_finished, ObjectFacts.moment(it, now)) },
        obj.at("spec", "ttlSecondsAfterFinished")?.text()?.toLongOrNull()?.let { ttl -> row(R.string.label_job_removed, if (end != null) ObjectFacts.moment(end.plusSeconds(ttl), now) else txt(R.string.job_removed_after, ObjectFacts.age(Duration.ofSeconds(ttl)))) },
      )
    val template = obj.at("spec", "template")
    return KindPage(stats, rows, txt(R.string.list_containers), containers(template?.at("spec")), details = placement(template))
  }

  /** A Job by how it ended, as its conditions say: some of its pods may have gone well in one that failed, or failed in one that tries again. Then when it began and how long it took. */
  internal fun jobEntry(j: JsonObject, ns: String?, now: Instant): Entry {
    val name = j.at("metadata", "name")?.text().orEmpty()
    val ended = Jobs.ended(j)?.at("type")?.text()
    val (state, ok) =
      when {
        ended == Jobs.COMPLETE -> R.string.stat_succeeded to true
        ended == Jobs.FAILED -> R.string.stat_failed to false
        j.at("spec", "suspend")?.text() == "true" -> R.string.stat_suspended to null
        j.at("status").int("active") > 0 -> R.string.stat_running to null
        else -> R.string.word_pending to null
      }
    val began = (j.at("status", "startTime") ?: j.at("metadata", "creationTimestamp"))?.text()?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val took = began?.let { start -> Jobs.finishedAt(j)?.let { txt(R.string.job_took, ObjectFacts.age(Duration.between(start, it))) } }
    return Entry(name, listOfNotNull(txt(state), began?.let { ObjectFacts.ago(it, now) }, took).joined(" · "), ok = ok, target = Ref("Job", ns, name))
  }

  /**
   * The containers of a Pod, init containers and sidecars first as its spec lists them, each with
   * its status and whether the pod's deletion stopped it ([PodDeletion.stoppedBy]); one the
   * kubelet reports and the spec does not name comes last.
   */
  fun podContainers(obj: JsonObject, pod: KubePod): List<PodContainer> {
    val statuses = (pod.status.initContainerStatuses + pod.status.containerStatuses).associateBy { it.name }
    val entries = containers(obj.at("spec"))
    val named = entries.mapTo(HashSet()) { it.title }
    fun row(spec: Entry, status: ContainerStatus?) = PodContainer(spec, status, stopped = status != null && PodDeletion.stoppedBy(pod, status))
    return entries.map { row(it, statuses[it.title]) } +
      statuses.values.filter { it.name !in named }.map { row(it.image.takeIf { i -> i.isNotBlank() }.let { i -> Entry(it.name, i?.let { raw(shortImage(it)) }, image = i) }, it) }
  }

  /**
   * The containers of a pod spec, init containers first (a sidecar is one that keeps running),
   * each with its name and its image as people say it. The full image and the ports fold under it.
   */
  fun containers(podSpec: JsonElement?): List<Entry> =
    ((podSpec?.at("initContainers") as? JsonArray).orEmpty().map { it to true } + (podSpec?.at("containers") as? JsonArray).orEmpty().map { it to false }).map { (c, init) ->
      // A port as its number, its protocol when not TCP, and its name: "53/UDP dns", kept on one line.
      val ports =
        (c.at("ports") as? JsonArray).orEmpty().mapNotNull { p ->
          val number = p.at("containerPort")?.text() ?: return@mapNotNull null
          val protocol = p.at("protocol")?.text()?.takeIf { it != "TCP" }
          listOfNotNull(number + (protocol?.let { "/$it" } ?: ""), p.at("name")?.text()).joinToString(NO_BREAK)
        }
      val image = c.at("image")?.text()
      val role = if (!init) null else if (c.at("restartPolicy")?.text() == "Always") txt(R.string.container_sidecar) else txt(R.string.container_init)
      Entry(
        c.at("name")?.text().orEmpty(),
        detail = listOfNotNull(role, image?.let { raw(shortImage(it)) }).joined(" · ").takeIf { role != null || image != null },
        image = image,
        more =
          listOfNotNull(
            ports.takeIf { it.isNotEmpty() }?.let { row(R.string.label_ports, it.joinToString(" · ")) },
          ) + ContainerStart.rows(c) + ContainerSetup.rows(c, podSpec) + ContainerProbes.rows(c) + ContainerHooks.rows(c, podSpec),
      )
    }

  /**
   * An image as people say it: without Docker Hub's name nor its `library/` path, and without
   * the digest when a tag names it; a digest alone is cut to 12 characters.
   */
  fun shortImage(image: String): String {
    val at = image.indexOf('@')
    val name = (if (at >= 0) image.substring(0, at) else image).removePrefix("docker.io/").removePrefix("library/")
    val tagged = name.substringAfterLast('/').contains(':')
    return if (at < 0 || tagged) name else name + "@" + image.substring(at + 1).substringAfter(':').take(12)
  }

  /** A size as Kubernetes writes it (16323848Ki, 16G) in GiB, MiB, KiB; anything else (500m) as it is. */
  fun bytes(q: String): String {
    val n = ContainerResources.quantity(q) ?: return q
    return when {
      // Less than a byte is no size: a count or a CPU.
      n > 0 && n < 1 -> q
      n >= GIB -> "%.1f GiB".format(java.util.Locale.ROOT, n / GIB)
      n >= MIB -> "%.0f MiB".format(java.util.Locale.ROOT, n / MIB)
      n >= KIB -> "%.0f KiB".format(java.util.Locale.ROOT, n / KIB)
      else -> "${n.toLong()} B"
    }
  }

  /** A CPU quantity (11950m, 12) as cores. */
  fun cores(q: String): Txt {
    val n = ContainerResources.quantity(q)
    // Rounded to a tenth, the number written the same in every locale ("12 cores", "0.5 cores").
    return n?.let { Math.round(it * 10) / 10.0 }?.let { plural(R.plurals.page_cores, if (it == 1.0) 1 else 2, if (it % 1.0 == 0.0) "${it.toLong()}" else "%.1f".format(java.util.Locale.ROOT, it)) } ?: raw(q)
  }

  private const val KIB = 1024L
  private const val MIB = KIB * 1024
  private const val GIB = MIB * 1024

  private fun decodedSize(base64: String): Int = runCatching { Base64.getDecoder().decode(base64).size }.getOrDefault(base64.length * 3 / 4)

  private fun JsonElement?.int(key: String, default: Int = 0): Int = (this?.at(key) as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: default
}

private const val NO_BREAK = "\u00A0"

/**
 * A container of a pod: what its spec says ([spec], as the page of a workload lists it: its
 * role, its image and what folds under it), how it runs ([status], null until the kubelet
 * reports it), and whether it ended because its pod was asked to go ([stopped]).
 */
data class PodContainer(val spec: Entry, val status: ContainerStatus?, val stopped: Boolean = false) {
  /** Cannot start, or ended in failure; an end the pod's deletion brought is none. */
  val failing: Boolean
    get() = status?.failing == true && !stopped

  /** Its devices that are unhealthy, one line each: the device, its driver or its resource, and what the driver says. None once it ended its work. */
  val unhealthyDevices: List<Txt>
    get() {
      if (status == null || stopped || status.completed) return emptyList()
      return status.allocatedResourcesStatus.flatMap { of ->
        of.resources.filter { it.unhealthy }.mapNotNull { d ->
          val (device, from) = if (of.name.startsWith(CLAIMED)) d.resourceID.substringAfterLast('/') to d.resourceID.substringBefore('/') else d.resourceID to of.name
          joined(" · ", txt(R.string.container_device_unhealthy, device, from), d.message?.takeIf { it.isNotBlank() }?.let(::raw))
        }
      }
    }

  /** What it does now in a word: the reason the kubelet gives, else Running or Waiting; Stopped when the pod's deletion ended it. */
  val state: Txt
    get() {
      if (stopped) return txt(R.string.container_stopped)
      val s = status?.state ?: return txt(R.string.container_waiting)
      val reason = s.waiting?.reason ?: s.terminated?.let { it.reason ?: if (it.failed) "Error" else "Completed" }
      return reason?.let(::raw) ?: txt(if (s.running != null) R.string.container_running else R.string.container_waiting)
    }

  /** Its [state], unless the page gives it as its [problem], and its restarts, unless it never ran; null when that leaves nothing. */
  fun line(problem: Txt?): Txt? = joined(" · ", state.takeIf { it != problem }, status?.takeIf { it.ran }?.restartCount?.let { plural(R.plurals.container_restarts, it, it) })

  private companion object {
    /** How the kubelet names the devices of a ResourceClaim among those of a container. */
    const val CLAIMED = "claim:"
  }
}
