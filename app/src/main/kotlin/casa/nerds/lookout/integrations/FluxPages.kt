package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Conditions.condition
import casa.nerds.lookout.integrations.Conditions.int
import casa.nerds.lookout.integrations.Conditions.isTrue
import casa.nerds.lookout.integrations.Conditions.namespace
import casa.nerds.lookout.integrations.Conditions.settingUp
import casa.nerds.lookout.integrations.Conditions.time
import casa.nerds.lookout.integrations.Conditions.why
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.ManagedFields
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Trouble
import casa.nerds.lookout.kube.WriteEnd
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.durationSaid
import casa.nerds.lookout.kube.goDuration
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.stat
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The pages of Flux's Kustomization and HelmRelease, and what is wrong with any Flux object, each read from one object's JSON. */
object FluxPages {
  const val KUSTOMIZE = "kustomize.toolkit.fluxcd.io"
  const val HELM = "helm.toolkit.fluxcd.io"
  const val SOURCE = "source.toolkit.fluxcd.io"

  /** How long a Flux object may wait for another: a large one takes many minutes to be healthy. */
  val WAIT_GRACE: Duration = Duration.ofMinutes(30)

  /** The API group of a Flux [kind]: a Kustomization, a HelmRelease, a source of either, or what brings new images to Git. */
  fun fluxGroup(kind: String): String =
    when (kind) {
      "Kustomization" -> KUSTOMIZE
      "HelmRelease" -> HELM
      in FluxImages.KINDS -> FluxImages.GROUP
      else -> SOURCE
    }

  /**
   * A Flux Kustomization: whether it is Ready, the revision it applied, the objects its failure
   * names, and where all that comes from. With its Git [repository], a revision opens its commit.
   */
  fun kustomization(obj: JsonObject, repository: JsonObject? = null, now: Instant = Instant.now()): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val status = obj.at("status")
    val (headline, problem) = fluxState(obj)
    val applied = status?.at("lastAppliedRevision")?.text()
    val attempted = status?.at("lastAttemptedRevision")?.text()
    // The revisions the list of the last changes has below: no row repeats one.
    val listed = status.list("history").mapNotNull { it.text("metadata", "revision") }
    val source = fluxSource(spec?.at("sourceRef"), ns)
    val needs = spec.list("dependsOn").mapNotNull { d -> d.at("name")?.text()?.let { Ref("Kustomization", d.at("namespace")?.text() ?: ns, it, KUSTOMIZE) } }
    val stats =
      listOfNotNull(
        // The commit alone fits a tile; the branch is in the list of changes, or in the row below.
        applied?.let { stat(shortRevision(it).substringAfter('@'), R.string.stat_applied_revision, attempted != null && attempted != it) },
      )
    val rows =
      listOfNotNull(
        source?.let { row(R.string.label_source, "${it.kind}/${it.name}") },
        spec?.at("path")?.text()?.let { row(R.string.label_path, it) },
        applied?.takeIf { it !in listed }?.let { row(R.string.label_applied_revision, it) },
        attempted?.takeIf { it != applied && it !in listed }?.let { row(R.string.label_attempted_revision, it) },
        spec?.at("interval")?.text()?.let { row(R.string.label_interval, durationSaid(it)) },
        spec?.at("prune")?.text()?.let { row(R.string.label_prune, txt(if (it == "true") R.string.word_on else R.string.word_off)) },
        spec?.at("targetNamespace")?.text()?.let { row(R.string.label_target_namespace, it) },
        needs.takeIf { it.isNotEmpty() }?.let { n -> row(R.string.label_depends_on, n.joinToString { it.name }) },
      )
    val url = repository?.at("spec", "url")?.text()
    val commits = listOfNotNull(applied, attempted).mapNotNull { r -> url?.let { Argo.commit(it, r.substringAfterLast(':')) }?.let { raw(r) to it } }.toMap()
    val failed = if (headline == R.string.state_not_ready) failedObjects(obj) else emptyList()
    return KindPage(
      stats,
      rows,
      headline = txt(headline),
      problem = problem,
      stopped = stopped(obj),
      links = listOfNotNull(source?.let { txt(R.string.link_source) to it }) + needs.map { txt(R.string.link_depends_on) to it },
      urls = commits,
      lists =
        listOf(EntryList("flux-failed", txt(R.string.list_flux_failed), failed), EntryList("flux-history", txt(R.string.list_flux_history), applied(status, url, now))).filter { it.entries.isNotEmpty() },
      health = health(obj, headline, now),
    )
  }

  /**
   * What a Kustomization applied last, the newest first, as Flux 2.7 and later keep it: one entry
   * for each set of manifests and way it ended, with the last revision that gave these manifests
   * and when they came. With its Git repository at [url], an entry opens what differs from the
   * manifests before, or else its commit.
   */
  private fun applied(status: JsonElement?, url: String?, now: Instant): List<Entry> {
    val kept = status.list("history")
    return kept.mapIndexedNotNull { i, entry ->
      val revision = entry.text("metadata", "revision") ?: return@mapIndexedNotNull null
      val came = came(kept, i)
      val before = kept.drop(i + 1).firstOrNull { it.text("digest") != entry.text("digest") }?.text("metadata", "revision")
      val commit = revision.substringAfterLast(':')
      Entry(
        shortRevision(revision),
        joined(" · ", came?.let { ObjectFacts.ago(it, now) }, entry.text("lastReconciledStatus")?.takeIf { it != SUCCEEDED }?.let(::raw)),
        url = url?.let { u -> before?.let { Argo.compare(u, it.substringAfterLast(':'), commit) } ?: Argo.commit(u, commit) },
      )
    }
  }

  /** When the manifests of the entry [i] of the history [kept] came. Those that came back keep the date of their first time: they came after the ones before them were last applied. */
  private fun came(kept: List<JsonElement>, i: Int): Instant? {
    val before = kept.drop(i + 1).firstOrNull { it.text("digest") != kept[i].text("digest") && it.text("lastReconciledStatus") in APPLIED }
    return listOfNotNull(dated(kept[i], "firstReconciled"), before?.let { dated(it, "lastReconciled") }).maxOrNull()
  }

  /**
   * When each set of manifests of the Kustomization [obj] was applied, the newest first, as Flux
   * 2.7 and later keep it. A set has an entry for each way it ended: it is told once, at the first
   * of them, and one that was refused was not applied. The revision of an entry is that of its last
   * reconciliation, so it does not tell which commit brought the manifests.
   */
  internal fun changes(obj: JsonObject): List<Instant> {
    val sets = mutableListOf<MutableList<JsonElement>>()
    for (entry in obj.at("status").list("history").filter { it.text("lastReconciledStatus") in APPLIED }) {
      if (sets.isNotEmpty() && sets.last().last().text("digest") == entry.text("digest")) {
        sets.last() += entry
      } else {
        sets += mutableListOf(entry)
      }
    }
    return sets.mapIndexedNotNull { i, set -> listOfNotNull(set.mapNotNull(::began).minOrNull(), sets.getOrNull(i + 1)?.let { dated(it.first(), "lastReconciled") }).maxOrNull() }
  }

  /** When the first reconciliation of [entry] began, as far as it is known: Flux dates it by its end, after the health checks, and keeps how long the last one took. One that failed its checks took their whole timeout each time. */
  private fun began(entry: JsonElement): Instant? {
    val took = goDuration(entry.text("lastReconciledDuration")).takeIf { entry.text("totalReconciliations") == "1" || entry.text("lastReconciledStatus") == UNHEALTHY }
    return dated(entry, "firstReconciled")?.minus(took ?: Duration.ZERO)
  }

  private fun dated(entry: JsonElement, field: String): Instant? = entry.text(field)?.let { runCatching { Instant.parse(it) }.getOrNull() }

  /** The way a reconciliation that went well ended, in the history Flux keeps. */
  private const val SUCCEEDED = "ReconciliationSucceeded"

  private const val UNHEALTHY = "HealthCheckFailed"

  /** How a reconciliation that applied the manifests ends. */
  private val APPLIED = setOf(SUCCEEDED, UNHEALTHY, "PruneFailed")

  /**
   * The objects the failure of a Kustomization names, each `Kind/namespace/name` with the state a
   * health check left it in, kept when its inventory or its health checks hold it: these say which
   * group its kind is of.
   */
  private fun failedObjects(obj: JsonObject): List<Entry> {
    val message = obj.condition("Ready")?.at("message")?.text() ?: return emptyList()
    val own = obj.namespace()
    val checked =
      obj.list("spec", "healthChecks").mapNotNull { c ->
        Ref(c.at("kind")?.text() ?: return@mapNotNull null, c.at("namespace")?.text() ?: own, c.at("name")?.text() ?: return@mapNotNull null, c.at("apiVersion")?.text()?.substringBefore('/', "")?.ifEmpty { null })
      }
    val held = (inventory(obj).orEmpty() + checked).associateBy { Triple(it.kind, it.namespace, it.name) }
    return NAMED.findAll(message)
      .mapNotNull { m ->
        val (kind, namespace, name, status) = m.destructured
        val ref = held[Triple(kind, namespace.ifEmpty { null }, name)] ?: return@mapNotNull null
        ref to status
      }
      .distinctBy { it.first }
      .map { (ref, status) -> Entry(ref.name, listOfNotNull(ref.kind, ref.namespace?.takeIf { it != own }, status.ifEmpty { null }).map(::raw).joined(" · "), ok = false, target = ref) }
      .toList()
  }

  /** `Deployment/shop/web status: 'InProgress'`, the namespace left out for a cluster-wide object and the state for one that could not be applied. */
  private val NAMED = Regex("""\b([A-Z][A-Za-z0-9]*)/(?:([a-z0-9-]+)/)?([a-z0-9](?:[a-z0-9.:_-]*[a-z0-9])?)(?: status: '(\w+)')?""")

  /**
   * What a Kustomization applied: its `status.inventory.entries`, each id written
   * `namespace_name_group_kind`, the namespace empty for a cluster-wide object. Null when it keeps no inventory.
   */
  fun inventory(obj: JsonObject): List<Ref>? {
    val entries = obj.at("status", "inventory", "entries") as? JsonArray ?: return null
    return entries.mapNotNull { e ->
      val parts = e.at("id")?.text()?.split('_')?.takeIf { it.size >= 4 } ?: return@mapNotNull null
      // A name may hold underscores: what lies between the namespace and the group is the name.
      Ref(parts.last(), parts.first().ifEmpty { null }, parts.subList(1, parts.size - 2).joinToString("_"), parts[parts.size - 2].ifEmpty { null })
    }
  }

  /** A Flux HelmRelease: whether it is Ready, the chart version it runs, and where the chart comes from. */
  fun helmRelease(obj: JsonObject): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val status = obj.at("status")
    val (headline, problem) = fluxState(obj)
    val chart = spec?.at("chart", "spec")
    val source = fluxSource(chart?.at("sourceRef") ?: spec?.at("chartRef"), ns)
    val current = status.list("history").firstOrNull()
    val version = current?.at("chartVersion")?.text() ?: status?.at("lastAppliedRevision")?.text()
    val attempted = status?.at("lastAttemptedRevision")?.text()
    val failures =
      listOf("installFailures" to R.string.intg_failures_install, "upgradeFailures" to R.string.intg_failures_upgrade, "failures" to R.string.intg_failures_reconcile)
        .mapNotNull { (k, what) -> status.int(k)?.takeIf { it > 0 }?.let { txt(what, it) } }
    val stats =
      listOfNotNull(
        (version ?: attempted)?.let { stat(it, R.string.stat_chart_version, attempted != null && version != null && attempted != version) },
        current?.at("version")?.text()?.let { stat(it, R.string.stat_release_revision) },
      )
    val release = Helm.releaseOf(obj)?.let { (namespace, name) -> txt(R.string.link_helm_release) to Ref(Helm.KIND, namespace, name, Helm.GROUP) }
    val rows =
      listOfNotNull(
        (chart?.at("chart")?.text() ?: current?.at("chartName")?.text())?.let { c -> row(R.string.label_chart, c + chart?.at("version")?.text()?.let { " · $it" }.orEmpty()) },
        source?.let { row(R.string.label_source, "${it.kind}/${it.name}") },
        // The chip names the release: the row is for one that is not simply deployed.
        current?.at("name")?.text()?.takeIf { release == null || current.text("status") != Helm.DEPLOYED }?.let { n -> row(R.string.label_release, "${current.at("namespace")?.text()?.let { "$it/" }.orEmpty()}$n" + current.at("status")?.text()?.let { " · $it" }.orEmpty()) },
        current?.at("appVersion")?.text()?.let { row(R.string.label_app_version, it) },
        attempted?.takeIf { it != version }?.let { row(R.string.label_attempted_version, it) },
        spec?.at("interval")?.text()?.let { row(R.string.label_interval, durationSaid(it)) },
        failures.takeIf { it.isNotEmpty() }?.let { row(R.string.label_failures, it.joined(", ")) },
      )
    return KindPage(stats, rows, headline = txt(headline), problem = problem, links = listOfNotNull(source?.let { txt(R.string.link_source) to it }, release), health = health(obj, headline, Instant.now()), stopped = stopped(obj))
  }

  /**
   * Why a Flux Kustomization, HelmRelease or source needs a person: its last reconciliation
   * failed, the one under way included when it tries again after a failure ([fluxRetrying]), or
   * it has been suspended for over [Attention.LEFT_OFF_GRACE]. Since when it is suspended is read from the
   * managed fields; a suspension they do not date is not reported. One that waits for another
   * ([fluxWaits]) did not fail: it needs a look after [WAIT_GRACE]. Reconciling otherwise, or not
   * Ready within [SETUP_GRACE] of its creation, is work under way.
   */
  fun fluxTrouble(obj: JsonObject, now: Instant): Trouble? {
    if (fluxSuspended(obj)) {
      val since = ManagedFields.since(obj.at("metadata", "managedFields"), "spec", "suspend")?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return null
      return if (Duration.between(since, now) > Attention.LEFT_OFF_GRACE) Trouble(txt(R.string.intg_suspended_for, ObjectFacts.age(Duration.between(since, now))), failing = false) else null
    }
    val ready = obj.condition("Ready")
    if (settingUp(obj, now)) return null
    return when (ready?.at("status")?.text()) {
      "False" -> {
        val waits = fluxWaits(obj)
        if (waits && !(time(ready.at("lastTransitionTime"))?.let { Duration.between(it, now) > WAIT_GRACE } ?: false)) null
        else Trouble(why(ready)?.let(::raw) ?: txt(R.string.state_not_ready), failing = !waits)
      }
      "Unknown" -> fluxRetrying(obj)?.let { Trouble(it, failing = true) }
      else -> null
    }
  }

  /** Whether a Flux object waits for one it depends on: its controller says so at each commit, until that one has applied it. */
  fun fluxWaits(obj: JsonObject): Boolean = obj.condition("Ready")?.let { it.at("status")?.text() == "False" && it.at("reason")?.text() == DEPENDENCY_NOT_READY } == true

  /** The names, with their namespaces, of the objects of its kind that the Flux [obj] depends on. */
  fun fluxDependsOn(obj: JsonObject): List<Pair<String, String>> =
    obj.list("spec", "dependsOn").mapNotNull { d -> d.at("name")?.text()?.let { (d.at("namespace")?.text() ?: obj.namespace().orEmpty()) to it } }

  /** What a Flux object is made from: a source, or the HelmChart a release names. A release that describes its chart is told by where that chart comes from. */
  fun fluxReads(obj: JsonObject): Ref? {
    val spec = obj.at("spec")
    return fluxSource(spec?.at("sourceRef") ?: spec?.at("chart", "spec", "sourceRef") ?: spec?.at("chartRef"), obj.namespace())
  }

  /** What Flux fetches for [obj], a release's chart being an object of its own; null when it fetches nothing, or what no controller of Flux does. */
  fun fluxFetches(obj: JsonObject): Ref? {
    val chart = obj.at("status", "helmChart")?.text()?.split('/')?.takeIf { it.size == 2 }
    if (chart != null) return Ref(FluxSources.HELM_CHART, chart[0], chart[1], SOURCE)
    return fluxReads(obj)?.takeIf { it.kind in FluxModule.SOURCES }
  }

  /** Whether Flux gave up on [obj] until it changes: its last retry failed. */
  fun gaveUp(obj: JsonObject): Boolean = obj.condition("Stalled").isTrue()

  /** What came of a reconcile of [obj] that is over. */
  fun reconciled(obj: JsonObject): WriteEnd {
    val ready = obj.condition("Ready")
    if (ready?.at("status")?.text() == "False") {
      val said = why(ready)?.let(::raw) ?: txt(R.string.intg_no_reason)
      return if (fluxWaits(obj)) WriteEnd(said, waits = true) else WriteEnd(said, trouble = true)
    }
    val status = obj.at("status")
    val fetched = status?.at("artifact", "revision")?.text()
    val applied = status.list("history").firstOrNull()?.at("chartVersion")?.text() ?: status?.at("lastAppliedRevision")?.text()
    return WriteEnd(
      when {
        fetched != null -> txt(R.string.write_flux_fetched, shortRevision(fetched))
        applied != null -> txt(R.string.write_flux_ready_at, shortRevision(applied))
        else -> txt(R.string.write_flux_reconciled)
      }
    )
  }

  /** Whether a Flux object stopped at what it is made from: its controller could not get it, and did not try to apply anything. */
  fun fluxLacksSource(obj: JsonObject): Boolean = obj.condition("Ready")?.let { it.at("status")?.text() == "False" && it.at("reason")?.text() in SOURCE_NOT_READY } == true

  private const val DEPENDENCY_NOT_READY = "DependencyNotReady"

  /** What kustomize-controller and helm-controller say when the source has nothing to give. */
  private val SOURCE_NOT_READY = setOf("ArtifactFailed", "SourceNotReady")

  /** Whether a person paused a Flux object: its controller leaves it as it is. */
  fun fluxSuspended(obj: JsonObject): Boolean = obj.at("spec", "suspend")?.text() == "true"

  /** Whether a Flux object is being reconciled: its controller sets Ready to Unknown at the start of every attempt, for as long as its health checks may take. */
  fun fluxReconciling(obj: JsonObject): Boolean = !fluxSuspended(obj) && obj.condition("Ready")?.at("status")?.text() == "Unknown"

  /**
   * Said of a Flux object that reconciles after an attempt that failed: a Kustomization keeps how
   * its last attempts ended (since Flux 2.7), a HelmRelease how many failed in a row. Null when
   * the last one went well, or when the controller does not tell.
   */
  private fun fluxRetrying(obj: JsonObject): Txt? {
    val last = obj.list("status", "history").firstOrNull()?.at("lastReconciledStatus")?.text()
    return when {
      last != null -> if (last == "ReconciliationSucceeded" || last == DEPENDENCY_NOT_READY) null else txt(R.string.intg_retrying_after, last)
      (obj.at("status").int("failures") ?: 0) > 0 -> txt(R.string.intg_retrying)
      else -> null
    }
  }

  /** The source a HelmChart [obj] is read from, by kind and name in its namespace. */
  fun chartSource(obj: JsonObject): Pair<String, String>? {
    val ref = obj.at("spec", "sourceRef") ?: return null
    return (ref.at("kind")?.text() ?: return null) to (ref.at("name")?.text() ?: return null)
  }

  /** What a Flux object is doing in a word (the string that says it), and what is wrong when it is not Ready. */
  internal fun fluxState(obj: JsonObject): Pair<Int, Txt?> {
    val ready = obj.condition("Ready")
    return when {
      fluxSuspended(obj) -> R.string.state_suspended to null
      ready.isTrue() -> R.string.state_ready to null
      ready == null || ready.at("status")?.text() == "Unknown" -> fluxRetrying(obj)?.let { R.string.state_not_ready to it } ?: (R.string.state_reconciling to null)
      else -> R.string.state_not_ready to (why(ready)?.let(::raw) ?: txt(R.string.intg_no_reason))
    }
  }

  /** The word for [obj] while a person holds it. */
  internal fun stopped(obj: JsonObject): Txt? = txt(R.string.state_suspended).takeIf { fluxSuspended(obj) }

  /** The health of the page of [obj], whose state is [headline]: one that reconciles is under way. */
  internal fun health(obj: JsonObject, headline: Int?, now: Instant): PageHealth? = PageHealth.PENDING.takeIf { headline == R.string.state_reconciling } ?: fluxTrouble(obj, now)?.health

  private fun fluxSource(ref: JsonElement?, ns: String?): Ref? {
    val name = ref?.at("name")?.text() ?: return null
    return Ref(ref.at("kind")?.text() ?: return null, ref.at("namespace")?.text() ?: ns, name, SOURCE)
  }

  /** `main@sha1:4be1a7f0c2d9` as `main@4be1a7f`; a version or a tag stays as it is. */
  fun shortRevision(revision: String): String {
    if (':' !in revision) return revision
    val digest = revision.substringAfterLast(':').take(7)
    return revision.substringBefore('@', "").let { if (it.isEmpty()) digest else "$it@$digest" }
  }
}
