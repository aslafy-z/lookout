package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The pages of the objects of Dynamic Resource Allocation ([Dra]): a ResourceClaim and a ResourceSlice. */
object DraPages {
  /**
   * Whether a claim got its devices, which ones and where, and the pods that use it. One made for
   * a pod waits until it has them; one made by hand may be needed by no pod. The pod that owns the
   * claim is named by its owner alone.
   */
  fun claim(obj: JsonObject): KindPage {
    val claim = Dra.claim(obj)
    val node = nodeOf(obj)
    val pods = claim.reservedFor.filter { it != claim.pod }.map { Entry(it, target = Ref("Pod", claim.namespace, it)) }
    val waits = !claim.allocated && claim.pod != null
    val headline =
      when {
        waits -> R.string.claim_waits
        !claim.allocated -> R.string.claim_not_allocated
        claim.reservedFor.isEmpty() -> R.string.claim_unused
        else -> R.string.claim_allocated
      }
    return KindPage(
      rows = listOfNotNull(obj.list("spec", "devices", "requests").mapNotNull(::asked).joinedOrNull()?.let { row(R.string.label_asks_for, it) }),
      listTitle = txt(R.string.list_devices).takeIf { claim.given.isNotEmpty() },
      entries = claim.given.map { given(it, node, trouble(obj, it.key)) },
      headline = txt(headline),
      health = PageHealth.PENDING.takeIf { waits },
      links = listOfNotNull(node?.let { txt(R.string.link_node) to Ref("Node", null, it) }),
      lists = listOfNotNull(EntryList("pods", txt(R.string.list_used_by), pods).takeIf { pods.isNotEmpty() }),
    )
  }

  /** The devices of a slice as the page of its node lists them, without who holds them: the claims are not read here. */
  fun slice(obj: JsonObject): KindPage {
    val node = obj.text("spec", "nodeName")
    val pool = obj.text("spec", "pool", "name")?.takeIf { it != node }
    val owned = obj.list("metadata", "ownerReferences").any { it.text("kind") == "Node" && it.text("name") == node }
    val poolLabel = txt(R.string.label_dra_pool)
    val devices = Dra.node(listOf(obj), null).flatMap { it.devices }.map { d -> d.copy(more = d.more.filter { (label, _) -> label != poolLabel }) }
    return KindPage(
      rows = listOfNotNull(obj.text("spec", "driver")?.let { row(R.string.label_driver, it) }, pool?.let { row(R.string.label_dra_pool, it) }),
      listTitle = txt(R.string.list_devices).takeIf { devices.isNotEmpty() },
      entries = devices,
      links = listOfNotNull(node?.takeIf { !owned }?.let { txt(R.string.link_node) to Ref("Node", null, it) }),
    )
  }

  /** The node whose devices were given: the only one the allocation lets the pods run on. */
  private fun nodeOf(claim: JsonObject): String? =
    claim
      .list("status", "allocation", "nodeSelector", "nodeSelectorTerms")
      .singleOrNull()
      .list("matchFields")
      .firstOrNull { it.text("key") == "metadata.name" && it.text("operator") == "In" }
      .list("values")
      .singleOrNull()
      .text()

  /** What one request asks for: a number of devices of a class, all of them, or the first that is free of several choices. */
  private fun asked(request: JsonElement): Txt? {
    val choices = request.list("firstAvailable").mapNotNull(::amount)
    return if (choices.isEmpty()) amount(request.at("exactly") ?: request) else txt(R.string.claim_first_free, choices.joined(", "))
  }

  private fun amount(request: JsonElement): Txt? {
    val named = request.text("deviceClassName") ?: return null
    return if (request.text("allocationMode") == "All") txt(R.string.claim_every, named) else raw("${request.text("count") ?: "1"} \u00d7 $named")
  }

  /** One device a claim got: the driver's words when it is not ready, whose it is, and its pool when that is not its [node]. */
  private fun given(given: Dra.Given, node: String?, trouble: String?): Entry {
    val pool = given.pool.takeIf { it.isNotEmpty() && it != node }
    val driver = if (pool == null) raw(given.driver) else txt(R.string.claim_driver_pool, given.driver, pool)
    return Entry(given.device, joined(" \u00b7 ", trouble?.let(::raw), txt(R.string.dra_admin).takeIf { given.admin }, driver), look = trouble != null)
  }

  /** What the driver says of [device] in the status of [claim] when it is not ready. */
  private fun trouble(claim: JsonObject, device: Dra.Key): String? =
    claim
      .list("status", "devices")
      .firstOrNull { it.text("driver") == device.driver && it.text("pool") == device.pool && it.text("device") == device.device }
      .list("conditions")
      .firstOrNull { it.text("type") == "Ready" && it.text("status") == "False" }
      ?.let { it.text("message")?.ifEmpty { null } ?: it.text("reason") }

  private fun List<Txt>.joinedOrNull(): Txt? = takeIf { it.isNotEmpty() }?.joined(", ")
}
