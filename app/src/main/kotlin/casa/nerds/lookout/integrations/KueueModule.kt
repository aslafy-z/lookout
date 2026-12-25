package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.integrations.Conditions.condition
import casa.nerds.lookout.integrations.Conditions.time
import casa.nerds.lookout.integrations.IntegrationReads.kept
import casa.nerds.lookout.integrations.Kueue.CLUSTER_QUEUE
import casa.nerds.lookout.integrations.Kueue.CLUSTER_QUEUES
import casa.nerds.lookout.integrations.Kueue.GROUP
import casa.nerds.lookout.integrations.Kueue.LOCAL_QUEUE
import casa.nerds.lookout.integrations.Kueue.LOCAL_QUEUES
import casa.nerds.lookout.integrations.Kueue.WORKLOAD
import casa.nerds.lookout.integrations.Kueue.WORKLOADS
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/** The queues of Kueue Now reads: the [cluster] ones, which have the quotas, and the [local] ones that feed them. */
data class KueueLists(val cluster: List<JsonObject>, val local: List<JsonObject> = emptyList())

/** The queues that let nothing in though nobody stopped them. What waits in a queue that works is no trouble: its own page says why. */
object KueueModule : IntegrationModule<KueueLists> {
  override val kind = IntegrationKind.KUEUE

  override val known = Known.each(GROUP, listOf("v1beta2", "v1beta1"), CLUSTER_QUEUE, LOCAL_QUEUE, WORKLOAD)

  override val lists = setOf(Listed(GROUP, CLUSTER_QUEUES, namespaced = false), Listed(GROUP, LOCAL_QUEUES))

  override val watched = mapOf(GROUP to setOf(CLUSTER_QUEUE, LOCAL_QUEUE))

  /** A queue closed for less than this may be one whose parts are being made. */
  private val GRACE: Duration = Duration.ofMinutes(5)

  override suspend fun read(kube: KubeClient, versionOf: VersionOf): KueueLists = coroutineScope {
    val kinds = IntegrationReads.Kinds()
    val local = async { kept(kinds, kube, versionOf, GROUP, LOCAL_QUEUE, LOCAL_QUEUES) }
    KueueLists(kept(kinds, kube, versionOf, GROUP, CLUSTER_QUEUE, CLUSTER_QUEUES, namespaced = false), local.await()).also { kinds.check() }
  }

  override fun problems(read: KueueLists, now: Instant): List<AttentionItem.OfModule> {
    fun items(kind: String, queues: List<JsonObject>) =
      queues.mapNotNull { q ->
        val why = Kueue.closed(q) ?: return@mapNotNull null
        val since = time(q.condition("Active").at("lastTransitionTime"))
        if (since != null && Duration.between(since, now) < GRACE) return@mapNotNull null
        val (namespace, name) = Attention.named(q)
        AttentionItem.OfModule(this.kind, kind, GROUP, namespace, name, why, failing = false, Reason.BLOCKED, holds = Kueue.waiting(q))
      }
    return (items(CLUSTER_QUEUE, read.cluster) + items(LOCAL_QUEUE, read.local)).sortedWith(compareBy({ it.namespace }, { it.name }))
  }

  /** Why an object that asked for a queue waits: it is suspended until its Workload is let in, which alone says so. */
  override suspend fun about(of: PageObject, kube: KubeClient, versionOf: VersionOf): EntryList? {
    val namespace = of.namespace
    if (of.group == GROUP || namespace == null || of.found.none { it.kind == kind && !it.unread }) return null
    val obj = of.json()
    val queue = ObjectFacts.labels(obj)[Kueue.QUEUE] ?: return null
    val uid = obj.text("metadata", "uid") ?: return null
    val workload = IntegrationReads.labelled(kube, versionOf, GROUP, WORKLOAD, WORKLOADS, namespace, "${Kueue.JOB_UID}=$uid").maxByOrNull { it.text("metadata", "creationTimestamp").orEmpty() }
    return Kueue.asked(queue, namespace, workload)?.let { EntryList("queue", txt(R.string.list_kq_queue), listOf(it)) }
  }

  override suspend fun page(of: PageObject, kube: KubeClient, versionOf: VersionOf): KindPage? = coroutineScope {
    if (of.group != GROUP) return@coroutineScope null
    suspend fun read(kind: String, plural: String, namespaced: String?): Kueue.Read =
      try {
        val version = versionOf(GROUP, kind)
        if (version == null) Kueue.Read() else Kueue.Read(IntegrationReads.items(kube.raw(KubeClient.collection("/apis/$GROUP/$version", plural, namespaced))))
      } catch (e: Exception) {
        if (e is CancellationException) throw e
        Kueue.Read(failed = ReadFailure.of(e))
      }
    when (of.kind) {
      CLUSTER_QUEUE -> async { read(LOCAL_QUEUE, LOCAL_QUEUES, null) }.let { Kueue.clusterQueue(of.json(), it.await()) }
      LOCAL_QUEUE -> async { read(WORKLOAD, WORKLOADS, of.namespace) }.let { Kueue.localQueue(of.json(), it.await()) }
      WORKLOAD -> Kueue.workload(of.json())
      else -> null
    }
  }

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? =
    if (group != GROUP) null
    else
      when (kind) {
        CLUSTER_QUEUE -> Kueue.clusterQueue(obj)
        LOCAL_QUEUE -> Kueue.localQueue(obj)
        WORKLOAD -> Kueue.workload(obj)
        else -> null
      }

  override fun groupTitle(trouble: String): Int = R.string.now_group_kq_closed
}
