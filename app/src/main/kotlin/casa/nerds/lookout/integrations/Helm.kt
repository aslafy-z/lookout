package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.saidFailure
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.YamlView
import casa.nerds.lookout.page.Causes
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.refuse
import casa.nerds.lookout.text.txt
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Base64
import java.util.zip.GZIPInputStream
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Where Helm keeps its releases: Secrets unless it runs with `HELM_DRIVER=configmap`. */
enum class HelmStorage(val plural: String, val kind: String) {
  SECRET("secrets", "Secret"),
  CONFIG_MAP("configmaps", "ConfigMap"),
}

/** One revision of a release, as the labels of the object that stores it tell. [uid] is that object's, empty when the list did not give it. */
data class HelmRevision(val namespace: String, val name: String, val revision: Int, val status: String, val modifiedAt: Instant?, val storage: HelmStorage, val uid: String = "") {
  /** The name Helm gives the object that stores this revision. */
  val storedAs: String
    get() = "${Helm.STORED_PREFIX}$name.v$revision"
}

/** A release: its [latest] revision and every revision kept, the newest first. */
data class HelmRelease(val latest: HelmRevision, val history: List<HelmRevision>) {
  val namespace: String
    get() = latest.namespace

  val name: String
    get() = latest.name
}

/**
 * The releases the credentials may list. [secretsDenied] says the Secrets could be listed
 * nowhere, so the releases kept in them, Helm's default, are unknown.
 */
data class HelmList(val releases: List<HelmRelease>, val secretsDenied: Boolean)

/** What discovery learned about Helm: releases exist, none do, or the Secrets that would tell cannot be listed. */
enum class HelmSeen {
  FOUND,
  NONE,
  DENIED,
}

/** An object the manifest of a release names. [namespace] is null when the manifest does not say. */
data class HelmObject(val apiVersion: String, val kind: String, val namespace: String?, val name: String) {
  val group: String
    get() = apiVersion.substringBeforeLast('/', "")

  val version: String
    get() = apiVersion.substringAfterLast('/')
}

/**
 * What one revision stores beyond its labels. [values] are the values given at install or
 * upgrade, as YAML, empty when none were: they may hold credentials, so they are shown only on
 * request and never written to disk; [given] are the same, to compare. [manifest] is what the chart rendered, as Helm applied it:
 * it holds the Secrets the chart makes, so it is shown only on request too. [flux] is the
 * namespace and name of the Flux HelmRelease the objects are labelled with.
 */
data class HelmPayload(
  val name: String,
  val namespace: String,
  val revision: Int,
  val status: String,
  val description: String?,
  val firstDeployed: Instant?,
  val lastDeployed: Instant?,
  val chart: String?,
  val chartVersion: String?,
  val appVersion: String?,
  val notes: String?,
  val values: String,
  val objects: List<HelmObject>,
  val flux: Pair<String, String>?,
  val manifest: String = "",
  val given: JsonObject = JsonObject(emptyMap()),
) {
  val summary: HelmSummary
    get() = HelmSummary(chart, chartVersion, appVersion, status)
}

/**
 * The part of a [HelmPayload] the history of a release shows, and the only part written to disk:
 * the chart with its version, the version of what it installs, and the status the payload held
 * when it was read. A row takes its status from the labels, which are read again.
 */
@Serializable data class HelmSummary(val chart: String?, val chartVersion: String?, val appVersion: String?, val status: String)

/** The object that stores a revision, with what a list of metadata gives of it. */
@Serializable data class HelmStored(val metadata: HelmStoredMeta = HelmStoredMeta())

@Serializable data class HelmStoredMeta(val name: String = "", val namespace: String = "", val labels: Map<String, String> = emptyMap(), val creationTimestamp: String? = null, val uid: String = "")

@Serializable data class HelmStoredList(val items: List<HelmStored> = emptyList())

@Serializable
private data class StoredRelease(
  val name: String = "",
  val namespace: String = "",
  val version: Int = 0,
  val info: StoredInfo = StoredInfo(),
  val chart: StoredChart = StoredChart(),
  val config: JsonObject? = null,
  val manifest: String = "",
)

@Serializable
private data class StoredInfo(
  val status: String = "",
  val description: String = "",
  val notes: String = "",
  @SerialName("first_deployed") val firstDeployed: String? = null,
  @SerialName("last_deployed") val lastDeployed: String? = null,
)

@Serializable private data class StoredChart(val metadata: StoredChartMeta = StoredChartMeta())

@Serializable private data class StoredChartMeta(val name: String = "", val version: String = "", val appVersion: String = "")

/** What a release in trouble needs, in words that end on the [command] when there is one, for a computer. */
data class HelmWayOut(val said: Txt, val command: String?)

/** Releases installed with the helm CLI or library, read from the objects Helm stores them in. */
object Helm {
  /** The pseudo kind and group a release goes by in Search, routes and links: Helm defines no API kind. */
  const val KIND = "Release"
  const val GROUP = "helm.sh"

  const val SECRET_TYPE = "helm.sh/release.v1"
  const val STORED_PREFIX = "sh.helm.release.v1."

  /** The label every storage object carries, as a selector. */
  const val SELECTOR = "owner=helm"

  const val DEPLOYED = "deployed"
  const val FAILED = "failed"
  private const val SUPERSEDED = "superseded"
  private const val UNINSTALLED = "uninstalled"
  private const val UNINSTALLING = "uninstalling"
  private const val PENDING = "pending-"
  private const val PENDING_INSTALL = "pending-install"

  /** An install, upgrade, rollback or uninstall that has not ended after this long has stopped: Helm was interrupted. */
  val PENDING_GRACE: Duration = Duration.ofMinutes(10)

  /** A payload is at most a Secret, 1 MiB, of gzip: past this once unpacked it is not a release. */
  private const val MAX_BYTES = 64 * 1024 * 1024

  /** The API groups whose removed versions the mapkubeapis plugin of Helm rewrites (its `config/Map.yaml`). */
  private val REMAPPED =
    setOf(
      "admissionregistration.k8s.io",
      "apiextensions.k8s.io",
      "apiregistration.k8s.io",
      "apps",
      "autoscaling",
      "batch",
      "certificates.k8s.io",
      "coordination.k8s.io",
      "extensions",
      "flowcontrol.apiserver.k8s.io",
      "networking.k8s.io",
      "policy",
      "rbac.authorization.k8s.io",
      "scheduling.k8s.io",
      "storage.k8s.io",
    )

  private val KEYED = Regex("(?i)passw|token|secret|credential|users?$|keys$")

  private const val FLUX_NAME = "helm.toolkit.fluxcd.io/name"
  private const val FLUX_NAMESPACE = "helm.toolkit.fluxcd.io/namespace"

  /** The revisions [items] store; an object without the labels of a revision is left out. */
  fun revisions(items: List<HelmStored>, storage: HelmStorage): List<HelmRevision> =
    items.mapNotNull { item ->
      val labels = item.metadata.labels
      val name = labels["name"]?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
      val revision = labels["version"]?.toIntOrNull() ?: return@mapNotNull null
      val modified = labels["modifiedAt"]?.toLongOrNull()?.let(Instant::ofEpochSecond) ?: item.metadata.creationTimestamp?.let { runCatching { Instant.parse(it) }.getOrNull() }
      HelmRevision(item.metadata.namespace, name, revision, labels["status"].orEmpty(), modified, storage, item.metadata.uid)
    }

  /**
   * What the summary of [revision] is kept under: the name and uid of the object that stores it.
   * Helm writes one object per revision and never rewrites its chart, and a release installed
   * again under the same name gets objects with other uids. Null without a uid.
   */
  fun summaryKey(revision: HelmRevision): String? = revision.uid.takeIf { it.isNotEmpty() }?.let { "${revision.storedAs}/$it" }

  /**
   * The revisions of [release] whose payload is still to be read for the history, the newest
   * first: every one but the latest, which the page reads itself, that has no summary in [known].
   */
  fun olderToRead(release: HelmRelease, known: Set<String>): List<HelmRevision> =
    release.history.filter { r -> r != release.latest && summaryKey(r).let { it != null && it !in known } }.sortedByDescending { it.revision }

  /** [summaries] without the ones of revisions [releases] no longer hold. */
  fun keptSummaries(summaries: Map<String, HelmSummary>, releases: List<HelmRelease>): Map<String, HelmSummary> {
    val stored = releases.flatMapTo(HashSet()) { r -> r.history.mapNotNull(::summaryKey) }
    return summaries.filterKeys { it in stored }
  }

  /** One release per namespace and name, by namespace then name, each with its revisions from the newest. */
  fun fold(revisions: List<HelmRevision>): List<HelmRelease> =
    revisions
      .groupBy { it.namespace to it.name }
      .values
      .map { all ->
        // A release moved from one storage to the other keeps its Secrets ahead of its ConfigMaps.
        val history = all.sortedWith(compareByDescending<HelmRevision> { it.revision }.thenBy { it.storage })
        HelmRelease(history.first(), history)
      }
      .sortedWith(compareBy({ it.namespace }, { it.name }))

  fun isPending(status: String): Boolean = status.startsWith(PENDING)

  /** Whether Helm leaves [status] only for as long as it works on the release. */
  private fun underWay(status: String): Boolean = isPending(status) || status == UNINSTALLING

  /** Since when [release] has been in a pending status, or uninstalling, for longer than [PENDING_GRACE], or null. */
  fun stuckSince(release: HelmRelease, now: Instant): Instant? =
    release.latest.modifiedAt?.takeIf { underWay(release.latest.status) && Duration.between(it, now) > PENDING_GRACE }

  /**
   * The state of a revision of [status] when it is not as expected, for the page of its
   * release and the glyph of its row: failed is broken, a pending one or one that uninstalls
   * under way until it is [stuck], then a look; deployed, superseded and uninstalled are as
   * expected (null).
   */
  fun pageHealth(status: String, stuck: Boolean): PageHealth? =
    when {
      status == DEPLOYED || status == SUPERSEDED || status == UNINSTALLED -> null
      status == FAILED -> PageHealth.FAIL
      underWay(status) && stuck -> PageHealth.WARN
      else -> PageHealth.PENDING
    }

  /** Why revision [revision] failed, as Helm wrote it in [description], from the cause on: a notice under the headline of its release. */
  fun failure(revision: Int, description: String): Notice = saidFailure(txt(R.string.helm_revision_failed, revision), raw(description), body = raw(Causes.of(description)))

  /** The newest revision of [release] under its latest that was deployed, the one to go back to; null when none is kept. */
  fun lastDeployed(release: HelmRelease): HelmRevision? = release.history.firstOrNull { ran(release, it) }

  /**
   * What [now] runs that [before], an earlier revision, did not: its chart with both versions, then
   * the values given that differ, each by its path as `--set` takes it. Never a value, which may be
   * a credential. Empty when the chart and the values are the same.
   */
  fun changed(before: HelmPayload, now: HelmPayload): List<String> {
    fun chart(p: HelmPayload) = listOfNotNull(p.chart.takeIf { before.chart != now.chart }, p.chartVersion).joinToString(" ")
    val (was, runs) = chart(before) to chart(now)
    return listOfNotNull("chart $was → $runs".takeIf { was != runs }) + paths(before.given, now.given)
  }

  /**
   * The paths, from [under], of what differs between [a] and [b]. Named whole: a list, a part only
   * one of them has, and what is under a key of credentials ([KEYED]), whose own keys may be tokens
   * or the names of people.
   */
  private fun paths(a: JsonObject, b: JsonObject, under: String = ""): List<String> =
    (a.keys + b.keys).flatMap { key ->
      val (x, y) = a[key] to b[key]
      val path = under + key.replace(".", "\\.")
      when {
        x == y -> emptyList()
        x is JsonObject && y is JsonObject && !KEYED.containsMatchIn(key) -> paths(x, y, "$path.")
        else -> listOf(path)
      }
    }

  /** The command that takes [release] back to [revision], for a computer; null for its latest and for one that never was deployed. */
  fun rollback(release: HelmRelease, revision: HelmRevision): String? =
    if (!ran(release, revision)) null
    else driver(revision) + "helm rollback ${release.name} ${revision.revision} -n ${release.namespace}"

  /** Whether [revision] is an earlier one of [release] that was deployed: Helm leaves a failed one "failed", and calls a deployed one "superseded" only once another took its place. */
  private fun ran(release: HelmRelease, revision: HelmRevision): Boolean = revision.revision < release.latest.revision && (revision.status == DEPLOYED || revision.status == SUPERSEDED)

  /**
   * The [objects] of the manifest of [release], one per API, whose API the cluster of [catalog] no
   * longer serves: `helm upgrade` builds what it stored before the new chart, and fails on them. A
   * kind the catalog does not hold may be one it could not read, so only one Kubernetes dropped
   * whole is named without it. None unless the latest revision is deployed: the next upgrade
   * starts from another one.
   */
  fun removed(release: HelmRelease, objects: List<HelmObject>, catalog: ApiCatalog?): List<HelmObject> {
    if (catalog == null || release.latest.status != DEPLOYED) return emptyList()
    val versions = catalog.kinds.associate { (it.type.group to it.kind) to it.versions }
    return objects
      .filter { o -> versions[o.group to o.kind]?.let { o.version !in it } ?: (o.group == "extensions" || (o.group == "policy" && o.kind == "PodSecurityPolicy")) }
      .distinctBy { it.apiVersion to it.kind }
  }

  /**
   * The command that rewrites the APIs [removed] in what Helm stored of [release], for a computer:
   * the plugin of the Helm project. Null when it does not know one of them: the upgrade would
   * fail on that one still.
   */
  fun remap(release: HelmRelease, removed: List<HelmObject>): String? =
    if (removed.isEmpty() || removed.any { it.group !in REMAPPED }) null else driver(release.latest) + "helm mapkubeapis ${release.name} --namespace ${release.namespace}"

  /** What a command for a computer starts with, for Helm to read [revision] where it is stored. */
  private fun driver(revision: HelmRevision): String = if (revision.storage == HelmStorage.CONFIG_MAP) "HELM_DRIVER=configmap " else ""

  /**
   * The way out for [release], null when it needs none or when Lookout knows none. Helm takes an upgrade over a
   * revision that failed, but refuses any over one left pending ("another operation (install/upgrade/rollback)
   * is in progress"): a rollback clears it, or an uninstall when that was the first install. One left uninstalling
   * takes no install under its name, and a second uninstall ends the first.
   */
  fun wayOut(release: HelmRelease, now: Instant): HelmWayOut? {
    val stuck = stuckSince(release, now) != null
    val good = lastDeployed(release)
    return when {
      !troubled(release, now) -> null
      release.latest.status == UNINSTALLING -> HelmWayOut(txt(R.string.helm_stuck_uninstall), uninstall(release))
      good != null -> HelmWayOut(txt(if (stuck) R.string.helm_stuck_back else R.string.helm_back_to, good.revision), rollback(release, good))
      !stuck -> null
      release.latest.status == PENDING_INSTALL -> HelmWayOut(txt(R.string.helm_stuck_install), uninstall(release))
      else -> HelmWayOut(txt(R.string.helm_stuck), null)
    }
  }

  private fun uninstall(release: HelmRelease): String = driver(release.latest) + "helm uninstall ${release.name} -n ${release.namespace}"

  /** Whether [release] needs a person: its latest revision failed, or has stopped half way. */
  fun troubled(release: HelmRelease, now: Instant): Boolean = release.latest.status == FAILED || stuckSince(release, now) != null

  /** How soon [release] needs a look: failed, then stopped half way, then anything but deployed, then the rest. */
  fun rank(release: HelmRelease, now: Instant): Int =
    when {
      release.latest.status == FAILED -> 0
      stuckSince(release, now) != null -> 1
      release.latest.status != DEPLOYED -> 2
      else -> 3
    }

  /** [releases] with what needs a look first, then by namespace and name. */
  fun byTrouble(releases: List<HelmRelease>, now: Instant): List<HelmRelease> = releases.sortedWith(compareBy({ rank(it, now) }, { it.namespace }, { it.name }))

  /** The releases whose name, namespace or status holds every word of [text]. */
  fun matching(releases: List<HelmRelease>, text: String): List<HelmRelease> {
    val words = text.lowercase().split(' ').filter { it.isNotEmpty() }
    return if (words.isEmpty()) releases else releases.filter { r -> words.all { it in r.name.lowercase() || it in r.namespace.lowercase() || it in r.latest.status } }
  }

  /** The releases as Search lists them. */
  fun indexed(releases: List<HelmRelease>): List<IndexedObject> =
    releases.map { r -> IndexedObject(KIND, r.namespace, r.name, group = GROUP, problem = r.latest.status.takeIf { it == FAILED || isPending(it) }) }

  /**
   * What the storage object [stored] holds of its revision. Only an object Helm wrote is read: a
   * Secret of Helm's type, or a ConfigMap Helm labelled, under the name of a revision.
   */
  fun decode(stored: JsonObject, storage: HelmStorage): HelmPayload {
    val meta = stored["metadata"] as? JsonObject
    val name = meta.text("name").orEmpty()
    val helms =
      when (storage) {
        HelmStorage.SECRET -> stored.text("type") == SECRET_TYPE
        HelmStorage.CONFIG_MAP -> (meta?.get("labels") as? JsonObject).text("owner") == "helm"
      }
    if (!helms || !name.startsWith(STORED_PREFIX)) refuse(txt(R.string.helm_not_a_release, name))
    val data = (stored["data"] as? JsonObject).text("release") ?: refuse(txt(R.string.helm_not_a_release, name))
    val bytes =
      try {
        // The API server encodes a Secret's data once more than Helm did.
        val helmEncoded = if (storage == HelmStorage.SECRET) Base64.getDecoder().decode(data).decodeToString() else data
        unpack(Base64.getDecoder().decode(helmEncoded.trim()))
      } catch (e: IllegalArgumentException) {
        refuse(txt(R.string.helm_unreadable, name))
      } catch (e: java.io.IOException) {
        refuse(txt(R.string.helm_unreadable, name))
      }
    val release =
      try {
        KubeClient.json.decodeFromString(StoredRelease.serializer(), bytes.decodeToString())
      } catch (e: kotlinx.serialization.SerializationException) {
        refuse(txt(R.string.helm_unreadable, name))
      }
    val objects = objects(release.manifest)
    return HelmPayload(
      name = release.name,
      namespace = release.namespace.ifEmpty { meta.text("namespace").orEmpty() },
      revision = release.version,
      status = release.info.status,
      description = release.info.description.trim().ifEmpty { null },
      firstDeployed = time(release.info.firstDeployed),
      lastDeployed = time(release.info.lastDeployed),
      chart = release.chart.metadata.name.ifEmpty { null },
      chartVersion = release.chart.metadata.version.ifEmpty { null },
      appVersion = release.chart.metadata.appVersion.ifEmpty { null },
      notes = release.info.notes.trim('\n').ifBlank { null },
      values = release.config?.takeIf { it.isNotEmpty() }?.let(YamlView::plain).orEmpty(),
      objects = objects.map { it.first },
      flux = objects.firstNotNullOfOrNull { (o, labels) -> labels[FLUX_NAME]?.let { (labels[FLUX_NAMESPACE] ?: o.namespace ?: release.namespace) to it } },
      manifest = release.manifest.trim('\n'),
      given = release.config ?: JsonObject(emptyMap()),
    )
  }

  /** Helm gzips a release before encoding it, unless it is tiny. */
  private fun unpack(bytes: ByteArray): ByteArray {
    val gzip = bytes.size > 3 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte() && bytes[2] == 8.toByte()
    if (!gzip) return bytes
    val out = ByteArrayOutputStream()
    GZIPInputStream(ByteArrayInputStream(bytes)).use { input ->
      val buffer = ByteArray(64 * 1024)
      while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        out.write(buffer, 0, n)
        if (out.size() > MAX_BYTES) throw java.io.IOException("too large")
      }
    }
    return out.toByteArray()
  }

  /** Helm writes times with the offset of the machine it ran on. */
  private fun time(text: String?): Instant? = text?.takeIf { it.isNotEmpty() }?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }?.takeIf { it.epochSecond > 0 }

  /** The objects [manifest] names, in its order, each with its labels. */
  fun objects(manifest: String): List<Pair<HelmObject, Map<String, String>>> = documents(manifest).mapNotNull(::objectOf)

  /** The YAML documents of [manifest], as their lines without comments and blanks. */
  private fun documents(manifest: String): List<List<String>> {
    val docs = mutableListOf<MutableList<String>>(mutableListOf())
    for (line in manifest.lineSequence()) {
      if (line == "---" || line.startsWith("--- ")) docs += mutableListOf<String>() else if (line.isNotBlank() && !line.trimStart().startsWith("#")) docs.last() += line.trimEnd()
    }
    return docs.filter { it.isNotEmpty() }
  }

  /**
   * The object one rendered document describes, read from its top-level `apiVersion` and `kind`
   * and the `name`, `namespace` and `labels` of its `metadata`, in block or flow style. A
   * document without a kind or a name (a list, a fragment) names no object.
   */
  private fun objectOf(lines: List<String>): Pair<HelmObject, Map<String, String>>? {
    var apiVersion: String? = null
    var kind: String? = null
    val meta = mutableMapOf<String, String>()
    val labels = mutableMapOf<String, String>()
    var i = 0
    while (i < lines.size) {
      val line = lines[i++]
      if (line.startsWith(" ") || line.startsWith("-")) continue
      val (key, value) = pair(line) ?: continue
      when (key) {
        "apiVersion" -> apiVersion = value
        "kind" -> kind = value
        "metadata" -> {
          if (value.startsWith("{")) {
            flow(value).forEach { (k, v) -> if (k == "labels") labels += flow(v) else meta[k] = v }
            continue
          }
          val block = lines.drop(i).takeWhile { it.startsWith(" ") }
          i += block.size
          val indent = block.firstOrNull()?.indent() ?: continue
          var j = 0
          while (j < block.size) {
            val child = block[j++]
            if (child.indent() != indent) continue
            val (k, v) = pair(child.trim()) ?: continue
            if (k != "labels") {
              meta[k] = v
            } else if (v.startsWith("{")) {
              labels += flow(v)
            } else {
              val inner = block.drop(j).takeWhile { it.indent() > indent }
              j += inner.size
              inner.mapNotNull { pair(it.trim()) }.forEach { (lk, lv) -> labels[lk] = lv }
            }
          }
        }
      }
    }
    val name = meta["name"]?.takeIf { it.isNotEmpty() } ?: return null
    return HelmObject(apiVersion ?: return null, kind?.takeIf { it.isNotEmpty() } ?: return null, meta["namespace"]?.takeIf { it.isNotEmpty() }, name) to labels
  }

  private fun String.indent(): Int = indexOfFirst { it != ' ' }

  /** `key: value` as its two sides, the value without quotes or a trailing comment. */
  private fun pair(line: String): Pair<String, String>? {
    val at = line.indexOf(':')
    if (at <= 0) return null
    val key = line.substring(0, at).trim().trim('"', '\'')
    if (at + 1 < line.length && line[at + 1] != ' ') return null
    return key to scalar(line.substring(at + 1))
  }

  private fun scalar(text: String): String {
    val t = text.trim()
    if (t.isNotEmpty() && (t[0] == '"' || t[0] == '\'')) t.indexOf(t[0], 1).takeIf { it > 0 }?.let { return t.substring(1, it) }
    return if (t.startsWith("{")) t else t.substringBefore(" #").trim()
  }

  /** The pairs of a flow mapping (`{name: x, labels: {a: b}}`), a nested mapping kept as text. */
  private fun flow(text: String): Map<String, String> {
    val inner = text.trim().removePrefix("{").removeSuffix("}")
    val parts = mutableListOf<String>()
    var depth = 0
    var start = 0
    inner.forEachIndexed { at, c ->
      when (c) {
        '{', '[' -> depth++
        '}', ']' -> depth--
        ',' -> if (depth == 0) {
          parts += inner.substring(start, at)
          start = at + 1
        }
      }
    }
    parts += inner.substring(start)
    return parts.mapNotNull { pair(it.trim()) }.toMap()
  }

  /**
   * Whether [list] holds the release [name] of [namespace]. The annotations of what Helm
   * installed outlive its release: Argo CD adopts such objects, renders the chart itself and
   * stores no release.
   */
  fun stores(list: HelmList?, namespace: String, name: String): Boolean = list?.releases.orEmpty().any { it.namespace == namespace && it.name == name }

  /** The name of an object that stores a revision: the release name, which may hold dots, then the revision. */
  private val STORED_NAME = Regex("""^sh\.helm\.release\.v1\.(.+)\.v(\d+)$""")

  /**
   * The revision the object [obj] of [kind] and [group] stores when Helm wrote it: a Secret of
   * Helm's type or a ConfigMap Helm labelled, under the name of a revision. The `name` and
   * `version` labels have to be there and agree with that name, as the release list requires
   * ([revisions]): an object without them is in no list the chip could open. The status is the
   * label's, empty without one. Null for any other object.
   */
  fun storedRevision(obj: JsonObject, kind: String, group: String): HelmRevision? {
    if (group.isNotEmpty()) return null
    val meta = obj["metadata"] as? JsonObject
    val labels = meta?.get("labels") as? JsonObject
    val storage =
      when {
        // The release list reads both drivers by the `owner=helm` label ([SELECTOR]): an object without it is in none.
        labels.text("owner") != "helm" -> return null
        kind == HelmStorage.SECRET.kind && obj.text("type") == SECRET_TYPE -> HelmStorage.SECRET
        kind == HelmStorage.CONFIG_MAP.kind -> HelmStorage.CONFIG_MAP
        else -> return null
      }
    val match = STORED_NAME.matchEntire(meta.text("name").orEmpty()) ?: return null
    val name = match.groupValues[1]
    val revision = match.groupValues[2].toIntOrNull() ?: return null
    if (labels.text("name") != name || labels.text("version")?.toIntOrNull() != revision) return null
    return HelmRevision(meta.text("namespace").orEmpty(), name, revision, labels.text("status").orEmpty(), null, storage)
  }

  /** The release a stored revision belongs to and its number, short, as its link names it: `homepage v3`. */
  fun storedName(revision: HelmRevision): String = "${revision.name} v${revision.revision}"

  /** The namespace and name of the release that manages an object, from the annotations Helm puts on what it installs. */
  fun managing(annotations: Map<String, String>): Pair<String, String>? {
    val name = annotations["meta.helm.sh/release-name"]?.takeIf { it.isNotEmpty() } ?: return null
    val namespace = annotations["meta.helm.sh/release-namespace"]?.takeIf { it.isNotEmpty() } ?: return null
    return namespace to name
  }

  /**
   * The namespace that stores the release a Flux HelmRelease installed, and its name: as its
   * status tells, else as helm-controller names it from the spec. Null while it has released nothing.
   */
  fun releaseOf(helmRelease: JsonObject): Pair<String, String>? {
    val meta = helmRelease["metadata"] as? JsonObject
    val spec = helmRelease["spec"] as? JsonObject
    val status = helmRelease["status"] as? JsonObject
    val name = meta.text("name") ?: return null
    val last = (status?.get("history") as? JsonArray)?.firstOrNull() as? JsonObject
    if (last == null && ((status?.get("lastReleaseRevision") as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0) == 0) return null
    val target = spec.text("targetNamespace")
    val release = last.text("name") ?: spec.text("releaseName") ?: target?.let { "$it-$name" } ?: name
    val namespace = status.text("storageNamespace") ?: spec.text("storageNamespace") ?: last.text("namespace") ?: target ?: meta.text("namespace") ?: return null
    return namespace to release
  }

  private fun JsonObject?.text(key: String): String? = (this?.get(key) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
}
