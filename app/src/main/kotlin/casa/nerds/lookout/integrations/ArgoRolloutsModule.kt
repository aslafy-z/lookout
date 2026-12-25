package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.integrations.ArgoRollouts.CLUSTER_TEMPLATE
import casa.nerds.lookout.integrations.ArgoRollouts.EXPERIMENT
import casa.nerds.lookout.integrations.ArgoRollouts.GROUP
import casa.nerds.lookout.integrations.ArgoRollouts.Phase
import casa.nerds.lookout.integrations.ArgoRollouts.ROLLOUT
import casa.nerds.lookout.integrations.ArgoRollouts.ROLLOUTS
import casa.nerds.lookout.integrations.ArgoRollouts.RUN
import casa.nerds.lookout.integrations.ArgoRollouts.TEMPLATE
import casa.nerds.lookout.integrations.IntegrationReads.listed
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.Change
import casa.nerds.lookout.kube.Conditions
import casa.nerds.lookout.kube.Conditions.condition
import casa.nerds.lookout.kube.Conditions.isTrue
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleEvent
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.QuietNow
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.WorkloadPods
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.net.URLEncoder
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/** The Rollouts whose update waits for a person, was aborted or does not go on. */
object ArgoRolloutsModule : IntegrationModule<List<JsonObject>> {
  override val kind = IntegrationKind.ARGO_ROLLOUTS

  override val known = Known.each(GROUP, listOf("v1alpha1"), ROLLOUT, RUN, TEMPLATE, CLUSTER_TEMPLATE, EXPERIMENT)

  override val searched = listOf(ResourceType(ROLLOUT, GROUP, "v1alpha1", ROLLOUTS, namespaced = true))

  override val words = mapOf("ro" to ROLLOUT, "rollouts" to ROLLOUT)

  override val lists = setOf(Listed(GROUP, ROLLOUTS))

  override val watched = mapOf(GROUP to setOf(ROLLOUT))

  override val pace = ReadPace.WORKLOADS

  override val reasonClass = "rollout"

  override val sensitive = setOf(RUN, TEMPLATE, CLUSTER_TEMPLATE, ROLLOUT, EXPERIMENT)

  override fun credentials(group: String, kind: String, obj: JsonObject): List<List<String>> = if (group == GROUP && kind in sensitive) AnalysisCredentials.paths(obj) else emptyList()

  override fun actions(group: String, kind: String, obj: JsonObject, path: String): List<ModuleWrite> = if (group == GROUP && kind == ROLLOUT) ArgoRolloutsWrites.actions(obj, path) else emptyList()

  override suspend fun read(kube: KubeClient, versionOf: VersionOf): List<JsonObject> = listed(kube, versionOf, GROUP, ROLLOUT, ROLLOUTS)

  override fun problems(read: List<JsonObject>, now: Instant): List<AttentionItem.OfModule> =
    read.mapNotNull { item(it, now) }.sortedWith(compareBy({ !it.failing }, { it.event?.at }, { it.namespace }, { it.name }))

  private fun item(obj: JsonObject, now: Instant): AttentionItem.OfModule? {
    if (leaving(obj) || Conditions.settingUp(obj, now)) return null
    val where = ArgoRollouts.standing(obj)
    val trouble =
      when (where.phase) {
        Phase.REFUSED -> Reason.CONFIG
        Phase.ABORTED -> Reason.DEGRADED
        Phase.FAILED -> Reason.FAILING
        Phase.WAITS -> Reason.APPROVAL
        else -> return null
      }
    val (namespace, name) = Attention.named(obj)
    val said = ArgoRollouts.headline(where, obj)
    val event = where.since?.let { ModuleEvent(said, it.toString(), lasting = true) }
    val lines = listOfNotNull(said.takeIf { event == null }, ArgoRollouts.place(obj).takeIf { where.phase == Phase.WAITS }, where.why)
    return AttentionItem.OfModule(this.kind, ROLLOUT, GROUP, namespace, name, if (lines.isEmpty()) raw("") else lines.joined("\n"), failing = where.phase != Phase.WAITS && ArgoRollouts.down(obj), trouble, event = event)
  }

  private fun leaving(obj: JsonObject): Boolean = obj.text("metadata", "deletionTimestamp") != null

  /** The updates that go on by themselves, between two versions; a controller tells since when from 1.11 on. */
  override fun underWay(read: List<JsonObject>, now: Instant): List<AttentionItem.OfModule> =
    read.mapNotNull { obj ->
      if (leaving(obj) || !ArgoRollouts.updating(obj) || ArgoRollouts.standing(obj).phase !in GOES_ON) return@mapNotNull null
      val (namespace, name) = Attention.named(obj)
      val said = txt(R.string.rollout_running)
      val since = Conditions.time(obj.at("status", "duration", "rolloutStartedAt"))
      val message = listOfNotNull(said, ArgoRollouts.place(obj)).joined(" · ")
      AttentionItem.OfModule(kind, ROLLOUT, GROUP, namespace, name, message, failing = false, trouble = Reason.PROGRESSING, event = since?.let { ModuleEvent(said, it.toString(), lasting = true) }, underWay = true)
    }

  private val GOES_ON = setOf(Phase.MOVING, Phase.PAUSED)

  /** The updates that ended lately: the version asked for is the stable one. */
  override fun changes(read: List<JsonObject>, now: Instant): List<Change> =
    read.mapNotNull { obj ->
      val end = Conditions.time(obj.condition("Completed").takeIf { it.isTrue() }.at("lastTransitionTime"))?.takeIf { QuietNow.recent(it, now) } ?: return@mapNotNull null
      val (namespace, name) = Attention.named(obj)
      Change(ROLLOUT, GROUP, namespace, name, txt(R.string.now_change_rollout), end)
    }

  /** A Rollout is read with its versions, which are ReplicaSets, and its pods. */
  override suspend fun page(of: PageObject, kube: KubeClient, versionOf: VersionOf): KindPage? {
    val namespace = of.namespace
    if (of.group != GROUP || of.kind != ROLLOUT || namespace == null) return null
    val obj = of.json()
    val picked = ArgoRollouts.selector(obj) ?: return null
    return coroutineScope {
      val pods = async { WorkloadPods.readOrFailure { kube.listPods(namespace, picked).items } }
      var unread: ReadFailure? = null
      val sets =
        try {
          IntegrationReads.items(kube.raw(KubeClient.collection("/apis/apps/v1", "replicasets", namespace) + "?labelSelector=" + URLEncoder.encode(picked, "UTF-8")))
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          unread = ReadFailure.of(e)
          null
        }
      val uid = obj.text("metadata", "uid")
      val own = sets?.filter { set -> set.list("metadata", "ownerReferences").any { uid != null && it.text("uid") == uid } }
      val run = pods.await()
      ArgoRollouts.rollout(obj, Instant.now(), own, unread).copy(pods = run.pods, podsRefused = run.refused)
    }
  }

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? =
    if (group != GROUP) null
    else
      when (kind) {
        ROLLOUT -> ArgoRollouts.rollout(obj, now)
        RUN -> ArgoRollouts.analysis(obj, now)
        TEMPLATE,
        CLUSTER_TEMPLATE -> ArgoRollouts.template(obj)
        else -> null
      }

  override fun groupTitle(trouble: String): Int =
    when (trouble) {
      Reason.CONFIG -> R.string.now_group_rollouts_refused
      Reason.DEGRADED -> R.string.now_group_rollouts_aborted
      Reason.APPROVAL -> R.string.now_group_rollouts_waits
      Reason.PROGRESSING -> R.string.now_group_rollouts_moving
      else -> R.string.now_group_rollouts_failed
    }
}
