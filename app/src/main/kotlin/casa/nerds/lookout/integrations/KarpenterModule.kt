package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.ModuleEvent
import casa.nerds.lookout.kube.ModuleObject
import casa.nerds.lookout.kube.ModuleTile
import casa.nerds.lookout.kube.PoolLabel
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.ScaleUpWord
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The NodePools and NodeClaims, both cluster-wide. */
data class KarpenterLists(val pools: List<JsonObject>, val claims: List<JsonObject>)

/** The NodePools that launch nothing (at their limits, or blocked) while pods wait, and the NodeClaims stuck before they are ready. */
object KarpenterModule : IntegrationModule<KarpenterLists> {
  private const val POOL = "NodePool"
  private const val CLAIM = "NodeClaim"

  /** How it begins a FailedScheduling of its own; the scheduler's begins with a count of nodes. */
  private const val NOT_PLACED = "Failed to schedule pod, "

  /** Every pool, in Search. */
  private val ALL = ModuleObject(POOL, Karpenter.GROUP, "", "")

  override val kind = IntegrationKind.KARPENTER

  override val known =
    Known.each(Karpenter.GROUP, listOf("v1"), POOL, CLAIM) + Known(Karpenter.AWS, "EC2NodeClass", listOf("v1")) + Known(Karpenter.AZURE, "AKSNodeClass", listOf("v1beta1"))

  override val lists = setOf(Listed(Karpenter.GROUP, "nodepools", namespaced = false), Listed(Karpenter.GROUP, "nodeclaims", namespaced = false))

  override val watched = mapOf(Karpenter.GROUP to setOf(POOL, CLAIM))

  /** Pods wait for what it launches. */
  override val pace = ReadPace.PODS

  override val reasonClass = "node-pool"

  override fun reasonClass(kind: String): String = if (kind == CLAIM) "node-claim" else reasonClass

  override val removalTaint = Karpenter.DISRUPTED_TAINT

  override val poolLabels =
    listOf(
      // https://karpenter.sh/docs/concepts/scheduling/ (well-known labels)
      PoolLabel("karpenter.sh/nodepool", "Karpenter"),
      // https://github.com/kubernetes-sigs/karpenter/blob/v0.31.0/pkg/apis/v1alpha5/labels.go (ProvisionerNameLabelKey)
      PoolLabel("karpenter.sh/provisioner-name", "Karpenter before v0.32"),
    )

  override fun scaleUp(reason: String, message: String): ScaleUpWord? =
    when {
      reason == "Nominated" -> ScaleUpWord(true, txt(R.string.kp_nominated, message.substringAfter(": ", message)))
      reason == "FailedScheduling" && message.startsWith(NOT_PLACED) -> ScaleUpWord(false, txt(R.string.kp_not_adding, message.removePrefix(NOT_PLACED)))
      else -> null
    }

  override fun named(kind: String): Txt = raw("Karpenter $kind")

  override suspend fun read(kube: KubeClient, versionOf: VersionOf): KarpenterLists = coroutineScope {
    val pools = async { IntegrationReads.listed(kube, versionOf, Karpenter.GROUP, POOL, "nodepools", namespaced = false) }
    val claims = async { IntegrationReads.listed(kube, versionOf, Karpenter.GROUP, CLAIM, "nodeclaims", namespaced = false) }
    KarpenterLists(pools.await(), claims.await())
  }

  override fun problems(read: KarpenterLists, now: Instant): List<AttentionItem.OfModule> = ofPools(read.pools) + ofClaims(read.claims, now)

  /** The pools at their limits or unable to launch: each stands only while pods wait for a node. */
  internal fun ofPools(pools: List<JsonObject>): List<AttentionItem.OfModule> =
    pools
      .mapNotNull { p ->
        val name = Attention.named(p).second
        val full = Karpenter.atLimits(p).map { "${it.resource} ${it.used}/${it.hard}" }
        val blocked = Karpenter.poolBlocked(p)
        when {
          blocked != null -> item(POOL, name, txt(R.string.now_node_pool_blocked, blocked), Reason.BLOCKED)
          full.isNotEmpty() -> item(POOL, name, txt(R.string.now_node_pool_limit, full.joinToString()), Reason.AT_LIMIT)
          else -> null
        }?.copy(waits = 0)
      }
      .sortedBy { it.name }

  /** The claims that fail to launch, whose node does not join or does not finish starting, the oldest first. */
  internal fun ofClaims(claims: List<JsonObject>, now: Instant): List<AttentionItem.OfModule> =
    claims
      .mapNotNull { c ->
        val state = Karpenter.claimState(c, now)
        val meta = c["metadata"] as? JsonObject
        if (!state.failing || meta?.get("deletionTimestamp") != null) return@mapNotNull null
        val pool = ((meta?.get("labels") as? JsonObject)?.get(Karpenter.NODEPOOL_LABEL) as? JsonPrimitive)?.contentOrNull.orEmpty()
        val said =
          txt(
            when (state.stage) {
              "Launched" -> R.string.now_node_claim_launch
              "Registered" -> R.string.now_node_claim_register
              else -> R.string.now_node_claim_initialize
            }
          )
        val event = state.since?.let { ModuleEvent(said, it.toString(), lasting = true) }
        item(CLAIM, Attention.named(c).second, state.message?.let(::raw) ?: if (event == null) said else raw(""), state.stage.orEmpty()).copy(event = event, place = pool)
      }
      .sortedWith(compareBy({ it.event?.at }, { it.name }))

  private fun item(kind: String, name: String, message: Txt, trouble: String) = AttentionItem.OfModule(this.kind, kind, Karpenter.GROUP, "", name, message, failing = false, trouble)

  /** The pools that can launch (Ready, under their limits) of all. */
  override fun tile(read: KarpenterLists?): ModuleTile {
    val pools = read?.pools
    return ModuleTile(pools?.let { raw("${it.size - states(read).size}/${it.size}") }, plural(R.plurals.now_tile_node_pools, pools?.size ?: 0), ALL)
  }

  /** The one pool [items] flag, a stuck claim flagging its own; else all of them. */
  override fun opens(tile: ModuleTile, items: List<AttentionItem.OfModule>): ModuleObject =
    items.map { if (it.kind == POOL) it.name else it.place }.filter { it.isNotEmpty() }.distinct().singleOrNull()?.let { ALL.copy(name = it) } ?: ALL

  override val stated = Karpenter.GROUP to POOL

  /** Why each pool that cannot launch does not. */
  override fun states(read: KarpenterLists): Map<String, Txt> =
    read.pools
      .mapNotNull { p ->
        val word = if (Karpenter.poolBlocked(p) != null) R.string.state_not_ready else if (Karpenter.atLimits(p).isNotEmpty()) R.string.kp_state_at_limit else null
        word?.let { Attention.named(p).second to txt(it) }
      }
      .toMap()

  override fun deletes(kind: String, group: String?): ModuleDelete? = KarpenterDeletes.unread(kind, group)

  override suspend fun deleted(kube: KubeClient, kind: String, group: String?, uid: String, path: String): ModuleDelete? = KarpenterDeletes.read(kube, kind, path)

  override val reaching: List<Reaching> = listOf("NodePool", CLAIM).map { kind -> Reaching.each(Karpenter.GROUP, kind, null) { obj, _ -> KarpenterDeletes.reaches(obj) } }

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? =
    when {
      group == Karpenter.GROUP && kind == CLAIM -> Karpenter.nodeClaim(obj, now)
      group == Karpenter.AWS && kind == "EC2NodeClass" -> Karpenter.nodeClass(group, obj)
      group == Karpenter.AZURE && kind == "AKSNodeClass" -> Karpenter.nodeClass(group, obj)
      else -> null
    }

  /** A pool lists its claims, which its name is enough to ask for: they are read with it, not after it. */
  override suspend fun page(of: PageObject, kube: KubeClient, versionOf: VersionOf): KindPage? = coroutineScope {
    if (of.group != Karpenter.GROUP || of.kind != POOL) return@coroutineScope null
    val claims = async { claimsOf(of.name, kube, versionOf) }
    Karpenter.nodePool(of.json(), claims.await())
  }

  /** The claim and the pool of a node Karpenter made; nothing for another one. */
  override suspend fun links(of: PageObject, kube: KubeClient, versionOf: VersionOf): List<Pair<Txt, Ref>> {
    if (of.kind != "Node" || of.group.isNotEmpty()) return emptyList()
    val node = of.json()
    val pool = node.text("metadata", "labels", Karpenter.NODEPOOL_LABEL) ?: return emptyList()
    val claim = Karpenter.claimOf(node, claimsOf(pool, kube, versionOf))?.text("metadata", "name")
    return listOfNotNull(claim?.let { txt(R.string.link_node_claim) to Ref(CLAIM, null, it, Karpenter.GROUP) }, txt(R.string.link_node_pool) to Ref(POOL, null, pool, Karpenter.GROUP))
  }

  private suspend fun claimsOf(pool: String, kube: KubeClient, versionOf: VersionOf): List<JsonObject> =
    IntegrationReads.labelled(kube, versionOf, Karpenter.GROUP, CLAIM, "nodeclaims", null, "${Karpenter.NODEPOOL_LABEL}=$pool")

  override fun groupTitle(trouble: String): Int = if (trouble == Reason.BLOCKED || trouble == Reason.AT_LIMIT) R.string.now_group_node_pools else R.string.now_group_node_claims
}
