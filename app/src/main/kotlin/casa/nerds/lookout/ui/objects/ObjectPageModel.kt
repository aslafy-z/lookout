package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.R
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.integrations.DesignedObject
import casa.nerds.lookout.kube.PullLogins
import casa.nerds.lookout.navigation.Links
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.kube.ConditionReadings
import casa.nerds.lookout.kube.ContainerResources
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.Managed
import casa.nerds.lookout.kube.ManagedFilter
import casa.nerds.lookout.kube.MemoryFull
import casa.nerds.lookout.kube.NamespaceDefaults
import casa.nerds.lookout.kube.ObjectEdits
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.Owned
import casa.nerds.lookout.kube.PodFailure
import casa.nerds.lookout.kube.PodLogs
import casa.nerds.lookout.kube.PodTrouble
import casa.nerds.lookout.kube.RepeatedFailures
import casa.nerds.lookout.kube.RolloutPhase
import casa.nerds.lookout.kube.RowHealth
import casa.nerds.lookout.kube.Verdict
import casa.nerds.lookout.kube.WorkloadWrites
import casa.nerds.lookout.navigation.builtIn
import casa.nerds.lookout.page.KeyValue
import casa.nerds.lookout.page.PageCopy
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.page.PagePart
import casa.nerds.lookout.page.PageProblem
import casa.nerds.lookout.page.PageModel
import casa.nerds.lookout.page.PageSection
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant

/** Whether Schema of this kind is always in the menu: the fields of a built-in kind are known, and a page of its own tells those of a custom one. */
val ObjectDetail.schemaFolded: Boolean
  get() = !Owned.reads(key.kind, explain?.group) || designed != null || page?.plain == false

/** What the header of [key]'s page says under its name: its kind and namespace. */
fun ObjectKey.subtitle(): String = listOfNotNull(kind, namespace).joinToString(" · ")

/** What the header of [key]'s page copies: its name, and its `lookout://` link in [cluster]. */
fun ObjectKey.copies(cluster: String?): List<PageCopy> = listOf(PageCopy(txt(R.string.copy_name), name), PageCopy(txt(R.string.copy_link), Links.text(this, cluster)))

/**
 * The page of a Kubernetes object, from what [ObjectViewModel] read of it in [cluster]: the
 * keys and values of its kind (a ConfigMap's, a Secret's, each hidden until shown), its details,
 * its conditions, its labels and annotations, its events and its YAML. What only its kind has
 * (tiles, containers, pods, endpoints, a rollout, the designed Overview of an integration's
 * object) is drawn above these by the screen. [log] is the line that says why it crashed,
 * [owned] the rows of its Resources tab, and [full] its container whose memory is at the limit.
 */
fun ObjectDetail.model(cluster: String?, log: String? = null, owned: Managed? = null, logins: PullLogins? = null, full: MemoryFull? = null): PageModel {
  val kind = page
  val card = card(log, logins, full)
  return PageModel(
    title = key.name,
    subtitle = key.subtitle(),
    copies = key.copies(cluster),
    // The kind stands under the name already: an object with nothing more to say of itself has no headline.
    headline = named,
    problem = joined("\n", problem, found).takeIf { card == null },
    health = health,
    failure = card,
    part = part(owned),
    sections =
      listOfNotNull(
        kind?.values?.takeIf { it.isNotEmpty() }?.let { PageSection.Values(kind.listTitle ?: txt(R.string.list_keys), it) },
        PageSection.Facts(txt(R.string.object_details), ownFacts, urls),
        PageSection.Conditions(txt(R.string.object_conditions), if (designed?.tellsCauses == true) emptyList() else conditions, toldConditions),
        PageSection.Values(txt(R.string.object_labels), ObjectFacts.shownLabels(labels).map { (k, v) -> KeyValue(k, v) }),
        PageSection.Values(txt(R.string.object_annotations), annotations.map { (k, v) -> KeyValue(k, v) }),
      ),
    yaml = yaml,
    maskedYaml = maskedYaml,
    events = events,
    eventsFailure = eventsFailure,
  )
}

/**
 * The worst of what the page lists while the state of its object is fine: the first of the [owned]
 * rows that need a look, or the failing pods and the quotas nearly full of a namespace. The page
 * of a quota has its rows right under its name, and no such line.
 */
private fun ObjectDetail.part(owned: Managed?): PagePart? {
  if (health != null || key.builtIn == "ResourceQuota") return null
  val rows = owned?.shown(ManagedFilter.LOOK).orEmpty()
  val worst = rows.firstOrNull()
  if (worst != null) {
    val why = worst.message ?: worst.states.takeIf { it.isNotEmpty() }?.joined(", ")
    val said = if (why == null) raw(worst.name) else raw(worst.name + ": ") + why
    val more = (rows.size - 1).takeIf { it > 0 }?.let { plural(R.plurals.page_part_more, it, it) }
    return PagePart(if (worst.health == RowHealth.FAIL) PageHealth.FAIL else PageHealth.WARN, listOfNotNull(said, more).joined(" · "))
  }
  val full = quotas.filter { it.full }.map { it.resource }.distinct()
  return listOfNotNull(
      failing.size.takeIf { it > 0 }?.let { plural(R.plurals.page_part_pods, it, it) },
      full.takeIf { it.isNotEmpty() }?.let { txt(R.string.page_part_quotas, it.joinToString()) },
    )
    .takeIf { it.isNotEmpty() }
    ?.let { PagePart(PageHealth.FAIL, it.joined(" · ")) }
}

/** The details of the object, without when it was made where a row of its kind's own (a run that started) tells the same time. */
private val ObjectDetail.ownFacts: List<Pair<Txt, Txt>>
  get() = facts.filterNot { (label, value) -> label == txt(R.string.label_created) && page?.rows.orEmpty().any { it.second == value } }

/** The state of the object; null for one that has no more to say of itself than its kind. */
private val ObjectDetail.named: Txt?
  get() = headline.takeUnless { it == raw(key.kind) }

/** The pod the state of the page tells of: the pod itself, the first of the workload that fails, or that of the run of a CronJob that failed. */
val ObjectDetail.failingPod: KubePod?
  get() = blamed ?: (pod?.let(::listOf) ?: pods).firstOrNull { it.problem != null && problem == raw(it.problem!!) }

/** What the cluster says is wrong with the object, in its own words: its problem, else why its rollout stopped, which the block of the rollout tells. */
val ObjectDetail.saidWrong: String?
  get() = ((problem ?: rollout?.failure?.body) as? Txt.Raw)?.value

/**
 * The container that keeps being killed for memory at [now], else the one whose memory is [full], when this object is where
 * its limit is set: it names the limit itself, or names none and got that of the namespace ([NamespaceDefaults]), and nothing
 * that made the object sets it back.
 */
fun ObjectDetail.memoryToRaise(now: Instant = Instant.now(), full: MemoryFull? = null): String? {
  val source = edits?.takeIf { ObjectEdits.Kind.RESOURCES in it.kinds && WorkloadWrites.controller(it.obj) == null } ?: return null
  val failing = failingPod
  val killed = (if (failing != null) PodFailure.of(failing).killed else RepeatedFailures.killed(pods, now) ?: full?.container) ?: return null
  val given = pods.any { pod -> NamespaceDefaults.of(pod).any { it.container == killed && it.limit && it.resource == ContainerResources.MEMORY } }
  return killed.takeIf { ObjectEdits.containers(source.obj).any { it.name == killed && (given || "limits.memory" in it.resources) } }
}

/**
 * What is wrong with an object whose state is no trouble by itself, the title of its card: the
 * next run of a CronJob, a claim bound to a volume that fills up, a workload whose old pods all
 * serve while its rollout stopped. Null when the state says it.
 */
private val ObjectDetail.trouble: Txt?
  get() =
    when {
      key.builtIn == "CronJob" -> problem
      key.builtIn == "PersistentVolumeClaim" && named == raw("Bound") -> problem
      problem != null -> null
      rollout?.told == RolloutPhase.FAILED -> txt(R.string.rollout_failed)
      rollout?.told == RolloutPhase.PAUSED -> txt(R.string.rollout_paused)
      else -> null
    }

/**
 * The card of an object in trouble ([PageProblem.card]). One whose pod fails says what happens
 * and what to read first, the [log] line that says why it crashed or what the kubelet said, with
 * what the pod gave ([logins]) a registry that refuses its image; so does one that crashed again and runs. One that is not ready with its memory [full] says that
 * first. The state of one whose designed Overview tells each cause ([DesignedObject.tellsCauses]) stays a headline.
 */
fun ObjectDetail.card(log: String? = null, logins: PullLogins? = null, full: MemoryFull? = null): Notice? {
  if (designed?.tellsCauses == true && problem == null) return null
  val told = ConditionReadings.of(conditions).filter { it.type in toldConditions && it.verdict <= Verdict.LOOK }
  // Progressing turns False when the deadline of the rollout passes, long after its pods stopped being ready.
  val since = told.firstOrNull { rollout == null || it.type != "Progressing" }?.since
  val failing = failingPod
  if (failing == null) {
    // Without a pod to tell why, the run of a CronJob is told by its Job; only its controller's own words are the cluster's.
    if (crashed != null) {
      // What stopped it is told of the container the log of the pod opens on.
      val stop = kubeletStops[crashed.pod.metadata.name]?.takeIf { PodLogs.target(crashed.pod, preferPrevious = true).container == crashed.container }
      val cause = PodTrouble.cause(crashed, log, stop)
      return PageProblem.card(named, joined("\n", problem, cause), health, since, joined("\n", full?.said, found), said = cause)
    }
    val why = runFailure.takeIf { problem != null && health == PageHealth.FAIL }
    return trouble?.let { PageProblem.card(it, joined("\n", named, why), health, told.firstOrNull()?.since, said = if (why == null) named else why as? Txt.Raw) } ?: PageProblem.card(named, problem, health, since, joined("\n", full?.said, found))
  }
  val words = PodTrouble.words(failing.problem, failing.restarts)
  val cause = PodTrouble.cause(failing, log, logins, kubeletStops[failing.metadata.name])
  val run = trouble
  // The page of the pod is titled by what happens to it, that of a CronJob by the run that failed, that of a workload by how many of its pods are ready.
  val (title, rest) =
    when {
      pod != null -> words to listOfNotNull(cause, if (failing.lost) txt(R.string.pod_lost_next) else named)
      // The cause comes last: a long one is cut, and the next run is not told elsewhere.
      run != null -> run to listOfNotNull(listOfNotNull(words, named).joined(" · "), cause)
      else -> named to listOfNotNull(words, cause)
    }
  // A pull error put in words is one the kubelet wrote, which the details keep whole.
  val said = PodFailure.of(failing).let { f -> f.said.takeIf { f.image != null } }?.let(::raw) ?: cause
  return PageProblem.card(title, rest.joined("\n"), health, since, said = said)
}
