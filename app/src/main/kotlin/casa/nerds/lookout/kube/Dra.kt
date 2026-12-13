package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Dynamic Resource Allocation (resource.k8s.io): the devices a pod claims, with what the
 * scheduler gave it, and the devices a node offers through its ResourceSlices, with the claim
 * that holds each. The shapes read are those of v1 and v1beta2, which are the same where read here.
 */
object Dra {
  const val GROUP = "resource.k8s.io"
  const val CLAIM = "ResourceClaim"
  const val SLICE = "ResourceSlice"

  /** Where the ResourceClaims of [namespace] (of the whole cluster when null) are listed, at [version]. */
  fun claimsPath(version: String, namespace: String?): String = KubeClient.collection("/apis/$GROUP/$version", "resourceclaims", namespace)

  /** Where the ResourceSlices of the devices of [node] are listed, at [version]. */
  fun slicesPath(version: String, node: String): String =
    KubeClient.collection("/apis/$GROUP/$version", "resourceslices", null) + "?fieldSelector=" + java.net.URLEncoder.encode("spec.nodeName=$node", "UTF-8")

  /** Whether the pod spec of [pod] names a claim at all: only then are its claims read. */
  fun claimsAny(pod: JsonElement?): Boolean = pod.at("spec", "resourceClaims").list().isNotEmpty()

  /** One device the scheduler gave a claim: for its request [request], [device] of [pool] of [driver]. */
  data class Given(val request: String, val driver: String, val pool: String, val device: String)

  /** A ResourceClaim as read: [given] once allocated, on [node] when its devices are local to one, and the pods it is [reservedFor]. */
  data class Claim(val namespace: String?, val name: String, val classes: List<String>, val given: List<Given>, val node: String?, val reservedFor: List<String>, val allocated: Boolean)

  fun claim(obj: JsonElement): Claim {
    val requests = obj.at("spec", "devices", "requests").list()
    // v1 and v1beta2 put the class under `exactly`; a request of `firstAvailable` names several, the first of each counts here.
    val classes = requests.mapNotNull { r -> r.at("exactly", "deviceClassName").text() ?: r.at("firstAvailable").list().firstOrNull().at("deviceClassName").text() ?: r.at("deviceClassName").text() }.distinct()
    val allocation = obj.at("status", "allocation")
    val given =
      allocation.at("devices", "results").list().mapNotNull { g ->
        Given(g.at("request").text().orEmpty(), g.at("driver").text() ?: return@mapNotNull null, g.at("pool").text().orEmpty(), g.at("device").text() ?: return@mapNotNull null)
      }
    // A claim of devices on one node says so by a node selector on metadata.name; network devices have a wider one.
    val node =
      allocation.at("nodeSelector", "nodeSelectorTerms").list().singleOrNull().at("matchFields").list()
        .firstOrNull { it.at("key").text() == "metadata.name" && it.at("operator").text() == "In" }
        .at("values").list().singleOrNull().text()
    val reserved = obj.at("status", "reservedFor").list().filter { it.at("resource").text() == "pods" }.mapNotNull { it.at("name").text() }
    return Claim(obj.at("metadata", "namespace").text(), obj.at("metadata", "name").text().orEmpty(), classes, given, node, reserved, allocation != null)
  }

  /**
   * The claims of a pod, one entry each under the name the pod gives it: the devices it got,
   * their driver, pool and node, the containers that use them and the other pods that share
   * them; or that it waits for them. [claims] are the ResourceClaims of the pod's namespace,
   * null when they could not be read. A claim made from a template is found by the pod's status.
   */
  fun podEntries(pod: JsonObject, claims: List<JsonObject>?): List<Entry> {
    val ns = pod.at("metadata", "namespace").text()
    val podName = pod.at("metadata", "name").text().orEmpty()
    val podNode = pod.at("spec", "nodeName").text()
    val generated = pod.at("status", "resourceClaimStatuses").list().associate { it.at("name").text().orEmpty() to it.at("resourceClaimName").text() }
    val byName = claims?.associateBy { it.at("metadata", "name").text() }
    val containers = (pod.at("spec", "initContainers").list() + pod.at("spec", "containers").list())
    return pod.at("spec", "resourceClaims").list().map { pc ->
      val name = pc.at("name").text().orEmpty()
      val template = pc.at("resourceClaimTemplateName").text()
      val claimName = pc.at("resourceClaimName").text() ?: generated[name]
      val users = containers.filter { c -> c.at("resources", "claims").list().any { it.at("name").text() == name } }.mapNotNull { it.at("name").text() }
      val read = claimName?.let { byName?.get(it) }?.let(::claim)
      val detail: Txt
      var ok: Boolean? = null
      var look = false
      when {
        // A template's claim is made once the pod is scheduled to be; until then it has no name.
        claimName == null -> {
          detail = txt(R.string.dra_claim_not_made)
          look = true
        }
        byName == null -> detail = txt(R.string.dra_claim_not_read)
        read == null -> {
          detail = txt(R.string.dra_claim_missing, claimName)
          ok = false
        }
        !read.allocated -> {
          detail = txt(R.string.dra_claim_pending)
          look = true
        }
        else -> {
          detail = given(read.given)
          ok = true
        }
      }
      val others = read?.reservedFor.orEmpty().filter { it != podName }
      // The pod's page names its node already, and drivers often name a node's pool after it: each is told once.
      val node = read?.node?.takeIf { it != podNode }
      val pools = read?.given?.map { it.pool }?.distinct()?.filter { it.isNotEmpty() && it != (read.node ?: podNode) }.orEmpty()
      Entry(
        name,
        detail = detail,
        ok = ok,
        look = look,
        target = claimName?.let { Ref(CLAIM, ns, it, GROUP) },
        facts =
          listOfNotNull(
            pools.takeIf { it.isNotEmpty() }?.let { row(R.string.label_dra_pool, it.joinToString(", ")) },
            node?.let { row(R.string.label_dra_node, it) },
            read?.classes?.takeIf { it.isNotEmpty() }?.let { row(R.string.label_dra_class, it.joinToString(", ")) },
            users.takeIf { it.isNotEmpty() }?.let { row(R.string.label_dra_used_by, it.joinToString(", ")) },
            others.takeIf { it.isNotEmpty() }?.let { row(R.string.label_dra_shared, plural(R.plurals.dra_shared_pods, it.size, it.size, it.joinToString(", "))) },
            template?.let { row(R.string.label_dra_template, it) },
          ),
      )
    }
  }

  /** The devices given, as people read them: "gpu-0 · gpu.example.com", several devices of a driver together. */
  private fun given(given: List<Given>): Txt =
    if (given.isEmpty()) txt(R.string.dra_claim_no_device)
    else given.groupBy { it.driver }.map { (driver, g) -> raw(g.joinToString(", ") { it.device } + " · " + driver) }.joined("; ")

  /**
   * The devices a node offers, one list a driver: each device with its model and memory, the
   * claim that holds it, and its attributes and capacity folded under it when it is free.
   * [slices] are the node's ResourceSlices; [claims] those of the cluster, null when they could
   * not be read, which leaves out what holds a device.
   */
  fun nodeDevices(slices: List<JsonObject>, claims: List<JsonObject>?): List<EntryList> {
    val holders = claims.orEmpty().map(::claim).flatMap { c -> c.given.map { g -> Triple(g.driver, g.pool, g.device) to c } }.groupBy({ it.first }, { it.second })
    return slices
      .groupBy { it.at("spec", "driver").text().orEmpty() }
      .toSortedMap()
      .map { (driver, ofDriver) ->
        val devices =
          ofDriver.flatMap { slice ->
            val pool = slice.at("spec", "pool", "name").text().orEmpty()
            slice.at("spec", "devices").list().map { d -> device(driver, pool, d, holders[Triple(driver, pool, d.at("name").text().orEmpty())].orEmpty(), claims != null) }
          }.sortedWith(compareBy(NaturalOrder) { it.title })
        val used = devices.count { it.target != null }
        EntryList("dra-$driver", plural(R.plurals.dra_devices_title, devices.size, driver, used, devices.size), devices)
      }
  }

  private fun device(driver: String, pool: String, d: JsonElement, heldBy: List<Claim>, holdersRead: Boolean): Entry {
    val attributes = (d.at("attributes") as? JsonObject).orEmpty().mapNotNull { (k, v) -> attribute(v)?.let { k to it } }.toMap()
    val capacity = (d.at("capacity") as? JsonObject).orEmpty().mapNotNull { (k, v) -> v.at("value").text()?.let { k to it } }.toMap()
    val model = attributes["model"] ?: attributes["productName"] ?: attributes["type"]
    val tainted = d.at("taints").list().isNotEmpty()
    val holder = heldBy.firstOrNull()
    val state =
      when {
        holder != null -> txt(R.string.dra_device_held, holder.namespace?.let { "$it/${holder.name}" } ?: holder.name)
        holdersRead -> txt(R.string.dra_device_free)
        else -> null
      }
    return Entry(
      d.at("name").text().orEmpty(),
      detail = joined(" · ", model?.let(::raw), capacity["memory"]?.let(::raw), state),
      look = tainted,
      target = holder?.let { Ref(CLAIM, it.namespace, it.name, GROUP) },
      facts = listOfNotNull(holder?.reservedFor?.takeIf { it.isNotEmpty() }?.let { row(R.string.label_dra_pods, it.joinToString(", ")) }),
      more =
        listOfNotNull(row(R.string.label_dra_pool, pool).takeIf { pool.isNotEmpty() }) +
          attributes.toSortedMap().map { (k, v) -> raw(k) to raw(v) } +
          capacity.toSortedMap().map { (k, v) -> raw(k) to raw(v) } +
          listOfNotNull(row(R.string.label_dra_driver, driver)),
    )
  }

  /** An attribute's value, whichever of its typed fields holds it. */
  private fun attribute(v: JsonElement): String? = listOf("string", "int", "bool", "version").firstNotNullOfOrNull { v.at(it).text() }

  /** The names of the claims [container] uses, with the request when it names one: "gpu", "gpus/big". */
  fun containerClaims(container: JsonElement?): List<String> =
    container.at("resources", "claims").list().mapNotNull { c -> c.at("name").text()?.let { n -> c.at("request").text()?.let { "$n/$it" } ?: n } }

  /** Device names in the order people count them: gpu-2 before gpu-10. */
  private object NaturalOrder : Comparator<String> {
    private val parts = Regex("\\d+|\\D+")

    override fun compare(a: String, b: String): Int {
      val x = parts.findAll(a).map { it.value }.toList()
      val y = parts.findAll(b).map { it.value }.toList()
      for (i in 0 until minOf(x.size, y.size)) {
        val p = x[i]
        val q = y[i]
        val c = if (p[0].isDigit() && q[0].isDigit()) p.length.compareTo(q.length).takeIf { it != 0 } ?: p.compareTo(q) else p.compareTo(q)
        if (c != 0) return c
      }
      return x.size.compareTo(y.size)
    }
  }

  private fun JsonElement?.at(vararg keys: String): JsonElement? {
    var current: JsonElement = this ?: return null
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return current
  }

  private fun JsonElement?.list(): List<JsonElement> = (this as? JsonArray).orEmpty()

  private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull
}
