package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Conditions.int
import casa.nerds.lookout.integrations.IntegrationReads.kept
import casa.nerds.lookout.integrations.Keda.AUTH
import casa.nerds.lookout.integrations.Keda.CLUSTER_AUTH
import casa.nerds.lookout.integrations.Keda.GROUP
import casa.nerds.lookout.integrations.Keda.JOB
import casa.nerds.lookout.integrations.Keda.OBJECT
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KindPages
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.txt
import java.net.URLEncoder
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/** What Now reads of KEDA: what scales workloads, and what starts Jobs. */
data class KedaLists(val objects: List<JsonObject>, val jobs: List<JsonObject> = emptyList())

/** The objects of KEDA that cannot scale, whose triggers cannot be read, or that are on their fallback. */
object KedaModule : IntegrationModule<KedaLists> {
  override val kind = IntegrationKind.KEDA

  override val known = Known.each(GROUP, listOf("v1alpha1"), OBJECT, JOB, AUTH, CLUSTER_AUTH)

  override val lists = setOf(Listed(GROUP, Keda.OBJECTS), Listed(GROUP, Keda.JOBS))

  override val watched = mapOf(GROUP to setOf(OBJECT, JOB))

  override val pace = ReadPace.WORKLOADS

  override val reasonClass = "scaler"

  override val sensitive = setOf(OBJECT, JOB, AUTH, CLUSTER_AUTH)

  /** The kinds of workload whose page looks for what scales it. */
  private val SCALED = setOf("Deployment", "StatefulSet", "ReplicaSet")

  override suspend fun read(kube: KubeClient, versionOf: VersionOf): KedaLists = coroutineScope {
    val kinds = IntegrationReads.Kinds()
    val jobs = async { kept(kinds, kube, versionOf, GROUP, JOB, Keda.JOBS) }
    KedaLists(kept(kinds, kube, versionOf, GROUP, OBJECT, Keda.OBJECTS), jobs.await()).also { kinds.check() }
  }

  override fun problems(read: KedaLists, now: Instant): List<AttentionItem.OfModule> =
    (read.objects.mapNotNull { item(OBJECT, it, now) } + read.jobs.mapNotNull { item(JOB, it, now) }).sortedWith(compareBy({ !it.failing }, { it.namespace }, { it.name }))

  private fun item(kind: String, obj: JsonObject, now: Instant): AttentionItem.OfModule? {
    if (obj.text("metadata", "deletionTimestamp") != null || Conditions.settingUp(obj, now)) return null
    val at = Keda.standing(obj, kind)
    val trouble = at.trouble ?: return null
    val (namespace, name) = Attention.named(obj)
    return AttentionItem.OfModule(this.kind, kind, GROUP, namespace, name, listOfNotNull(at.said, at.why).joined("\n"), failing = trouble == Reason.FAILING, trouble)
  }

  /** A ScaledJob is read with the Jobs it started. */
  override suspend fun page(of: PageObject, kube: KubeClient, versionOf: VersionOf): KindPage? {
    val namespace = of.namespace
    if (of.group != GROUP || of.kind != JOB || namespace == null) return null
    val now = Instant.now()
    val title = txt(R.string.list_keda_jobs)
    return try {
      val path = KubeClient.collection("/apis/batch/v1", "jobs", namespace) + "?labelSelector=" + URLEncoder.encode("${Keda.OF_JOB}=${of.name}", "UTF-8")
      val jobs = IntegrationReads.items(kube.raw(path)).sortedByDescending { it.text("metadata", "creationTimestamp").orEmpty() }
      Keda.scaledJob(of.json(), now, EntryList("jobs", title, jobs.map { KindPages.jobEntry(it, namespace, now) }, txt(R.string.keda_no_jobs)), jobs.count { (it.at("status").int("active") ?: 0) > 0 })
    } catch (e: Exception) {
      if (e is CancellationException) throw e
      Keda.scaledJob(of.json(), now, EntryList("jobs", title, emptyList(), unread = listOf("Job")))
    }
  }

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? =
    if (group != GROUP) null
    else
      when (kind) {
        OBJECT -> Keda.scaledObject(obj, now)
        JOB -> Keda.scaledJob(obj, now)
        AUTH,
        CLUSTER_AUTH -> Keda.authentication(obj)
        else -> null
      }

  /** What scales a workload, told on its page also while it is paused or at no replica, when there is no autoscaler to say so. */
  override suspend fun guard(of: PageObject, kube: KubeClient, versionOf: VersionOf): WorkloadGuard? {
    val namespace = of.namespace
    if (of.group != "apps" || of.kind !in SCALED || namespace == null) return null
    val scaler =
      IntegrationReads.labelled(kube, versionOf, GROUP, OBJECT, Keda.OBJECTS, namespace).firstOrNull { o -> Keda.target(o)?.let { it.group == null && it.kind == of.kind && it.name == of.name } == true } ?: return null
    return WorkloadGuard { _, _ -> Keda.row(scaler) }
  }

  /** What a trigger signs in with, and the token of a HashiCorp Vault, may be typed in the object itself. */
  override fun credentials(group: String, kind: String, obj: JsonObject): List<List<String>> =
    if (group != GROUP) emptyList()
    else
      when (kind) {
        OBJECT,
        JOB -> Keda.credentials(obj)
        AUTH,
        CLUSTER_AUTH -> listOf(listOf("spec", "hashiCorpVault", "credential", "token"))
        else -> emptyList()
      }

  override fun groupTitle(trouble: String): Int =
    when (trouble) {
      Reason.FAILING -> R.string.now_group_keda_jobs
      Reason.UNREAD -> R.string.now_group_keda_unread
      Reason.DEGRADED -> R.string.now_group_keda_fallback
      else -> R.string.now_group_keda_stuck
    }
}
