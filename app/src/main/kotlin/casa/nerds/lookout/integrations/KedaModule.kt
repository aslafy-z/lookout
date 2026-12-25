package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationReads.kept
import casa.nerds.lookout.integrations.Keda.AUTH
import casa.nerds.lookout.integrations.Keda.CLUSTER_AUTH
import casa.nerds.lookout.integrations.Keda.GROUP
import casa.nerds.lookout.integrations.Keda.JOB
import casa.nerds.lookout.integrations.Keda.OBJECT
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.Conditions
import casa.nerds.lookout.kube.Conditions.int
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KindPages
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.NamedBy
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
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
      val jobs = jobs(kube, namespace, of.name).sortedByDescending { it.text("metadata", "creationTimestamp").orEmpty() }
      Keda.scaledJob(of.json(), now, EntryList("jobs", title, jobs.map { KindPages.jobEntry(it, namespace, now) }, txt(R.string.keda_no_jobs)), jobs.count(::runs))
    } catch (e: Exception) {
      if (e is CancellationException) throw e
      Keda.scaledJob(of.json(), now, EntryList("jobs", title, emptyList(), unread = listOf("Job")))
    }
  }

  /** The Jobs the ScaledJob [name] of [namespace] started. */
  private suspend fun jobs(kube: KubeClient, namespace: String, name: String): List<JsonObject> =
    IntegrationReads.items(kube.raw(KubeClient.collection("/apis/batch/v1", "jobs", namespace) + "?labelSelector=" + URLEncoder.encode("${Keda.OF_JOB}=$name", "UTF-8")))

  private fun runs(job: JsonObject): Boolean = (job.at("status").int("active") ?: 0) > 0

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

  /** Behind a Secret, the TriggerAuthentications that read it. A ClusterTriggerAuthentication reads its own in the namespace of KEDA, which nothing here tells. */
  override suspend fun needing(of: PageObject, kube: KubeClient, versionOf: VersionOf): NamedBy.Found {
    val namespace = of.namespace ?: return NamedBy.Found()
    return of.among(kind, GROUP, listOf(AUTH), versionOf) {
      val read = IntegrationReads.within(kube, versionOf, GROUP, AUTH, Keda.AUTHS, namespace)
      if (read == null) NamedBy.Found(unread = listOf(AUTH)) else NamedBy.Found(read.mapNotNull { Keda.reads(it, of.name) })
    }
  }

  override fun actions(group: String, kind: String, obj: JsonObject, path: String): List<ModuleWrite> = if (group == GROUP) KedaWrites.actions(kind, obj, path) else emptyList()

  override fun deletes(kind: String, group: String?): ModuleDelete? =
    when {
      group != null && group != GROUP -> null
      kind == OBJECT -> ModuleDelete(note = txt(R.string.delete_keda_unknown))
      kind == JOB -> ModuleDelete()
      else -> null
    }

  /** The workload of a ScaledObject stays at the replicas it has; the Jobs of a ScaledJob go with it, those that run too. */
  override suspend fun deleted(kube: KubeClient, kind: String, group: String?, uid: String, path: String): ModuleDelete? {
    val obj = kube.raw(path)
    if (obj.text("apiVersion")?.substringBefore('/') != GROUP) return null
    if (kind == OBJECT) return Keda.deleted(obj, replicas(kube, obj))
    val (namespace, name) = Attention.named(obj)
    val running = runCatching { jobs(kube, namespace.orEmpty(), name).count(::runs) }.getOrNull()
    return ModuleDelete(warning = running?.takeIf { it > 0 }?.let { plural(R.plurals.delete_keda_running, it, it) }, unread = if (running == null) listOf("Job") else emptyList())
  }

  /** How many replicas the workload [obj] scales asks for now; null when it could not be read, or is of a kind Kubernetes does not have. */
  private suspend fun replicas(kube: KubeClient, obj: JsonObject): Int? {
    val target = Keda.target(obj)?.takeIf { it.group == null } ?: return null
    val type = ResourceTypes.forKind(target.kind) ?: return null
    return runCatching { kube.raw(type.path(target.namespace, target.name)) }.getOrNull()?.at("spec").int("replicas")
  }

  /** What scales a workload, told on its page with the autoscaler it made, and also while it is paused and has none. */
  override suspend fun guard(of: PageObject, kube: KubeClient, versionOf: VersionOf): WorkloadGuard? {
    val namespace = of.namespace
    if (of.group != "apps" || of.kind !in SCALED || namespace == null) return null
    val scaler =
      IntegrationReads.labelled(kube, versionOf, GROUP, OBJECT, Keda.OBJECTS, namespace).firstOrNull { o -> Keda.target(o)?.let { it.group == null && it.kind == of.kind && it.name == of.name } == true } ?: return null
    return object : WorkloadGuard {
      override val autoscaler = Keda.autoscaler(scaler)

      override fun row(pods: List<KubePod>, autoscalers: List<JsonObject>): Entry = Keda.row(scaler, autoscalers.firstOrNull { it.text("metadata", "name") == autoscaler })
    }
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
