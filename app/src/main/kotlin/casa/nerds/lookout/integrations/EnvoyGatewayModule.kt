package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationReads.kept
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.GatewayPages
import casa.nerds.lookout.kube.GatewayPages.Obj
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/** The policies of Envoy Gateway of the cluster, each with its kind. */
data class EnvoyLists(val policies: List<Obj>)

/** The policies a Gateway refuses or none has taken, and those that apply to a route or a Gateway, on its page. */
object EnvoyGatewayModule : IntegrationModule<EnvoyLists> {
  override val kind = IntegrationKind.ENVOY_GATEWAY

  override val known = Known.each(EnvoyPolicies.GROUP, listOf("v1alpha1"), *EnvoyPolicies.KINDS.keys.toTypedArray())

  override val lists = EnvoyPolicies.KINDS.values.map { Listed(EnvoyPolicies.GROUP, it) }.toSet()

  override val watched = mapOf(EnvoyPolicies.GROUP to EnvoyPolicies.KINDS.keys)

  override val reasonClass = "policy"

  override suspend fun read(kube: KubeClient, versionOf: VersionOf): EnvoyLists = coroutineScope {
    val kinds = IntegrationReads.Kinds()
    val read = EnvoyPolicies.KINDS.map { (kind, plural) -> async { kept(kinds, kube, versionOf, EnvoyPolicies.GROUP, kind, plural).map { Obj(kind, it) } } }.awaitAll()
    kinds.check()
    EnvoyLists(read.flatten())
  }

  override fun problems(read: EnvoyLists, now: Instant): List<AttentionItem.OfModule> =
    read.policies
      .mapNotNull { p ->
        val trouble = EnvoyPolicies.trouble(p, now) ?: return@mapNotNull null
        val (namespace, name) = Attention.named(p.json)
        AttentionItem.OfModule(kind, p.kind, EnvoyPolicies.GROUP, namespace, name, trouble.message, trouble.failing, reasonClass)
      }
      .sortedWith(compareBy({ it.severity }, { it.namespace }, { it.name }))

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? = if (group == EnvoyPolicies.GROUP && kind in EnvoyPolicies.KINDS) EnvoyPolicies.page(kind, obj) else null

  /** The policies of a route, read in its namespace and those of its Gateways, or of a Gateway. A namespace whose policies are refused is named: what they ask for is not known. */
  override suspend fun about(of: PageObject, kube: KubeClient, versionOf: VersionOf): EntryList? = coroutineScope {
    val route = of.kind in GatewayPages.ROUTE_KINDS
    if (of.group != GatewayPages.GROUP || !route && of.kind != "Gateway" || of.found.none { it.kind == kind && !it.unread }) return@coroutineScope null
    val obj = of.json()
    val kinds = if (route) EnvoyPolicies.ON_ROUTES else EnvoyPolicies.KINDS
    val reads =
      (if (route) EnvoyPolicies.namespaces(obj) else listOfNotNull(of.namespace)).flatMap { ns -> kinds.map { (kind, plural) -> async { policies(kube, versionOf, ns, kind, plural) } } }.awaitAll()
    val policies = reads.flatMap { it.policies.orEmpty() }
    val unread = reads.filter { it.policies == null }.groupBy({ it.namespace }, { it.kind }).map { (ns, refused) -> Entry(ns, txt(R.string.envoy_unread, refused.joinToString())) }
    val entries = (if (route) EnvoyPolicies.ofRoute(of.kind, obj, policies) else EnvoyPolicies.ofGateway(obj, policies)) + unread
    EntryList("envoy-policies", txt(R.string.envoy_policies), entries).takeIf { entries.isNotEmpty() }
  }

  /** The policies of a [kind] in a [namespace], null when they could not be read. */
  private class Read(val namespace: String, val kind: String, val policies: List<Obj>?)

  private suspend fun policies(kube: KubeClient, versionOf: VersionOf, namespace: String, kind: String, plural: String): Read {
    val version = versionOf(EnvoyPolicies.GROUP, kind) ?: return Read(namespace, kind, emptyList())
    val read =
      try {
        IntegrationReads.items(kube.raw(KubeClient.collection("/apis/${EnvoyPolicies.GROUP}/$version", plural, namespace))).map { Obj(kind, it) }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        null
      }
    return Read(namespace, kind, read)
  }

  override fun groupTitle(trouble: String): Int = R.string.now_group_policies
}
