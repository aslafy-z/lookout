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
 * Devices given through claims, as a line of the Resources section that opens to each of
 * [devices]: those of one claim of a pod, or of one driver of a machine, which says how many of
 * them ([of]) are [held]. [look] marks one that asks for a look: a pod waits, a device is tainted.
 */
data class DeviceGroup(val name: String, val short: Txt, val look: Boolean = false, val words: Txt? = null, val held: Int? = null, val of: Int? = null, val devices: List<Entry> = emptyList())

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

  /** Whether [podSpec] names a claim at all: only then are the claims read. */
  fun claimsAny(podSpec: JsonElement?): Boolean = podSpec.at("resourceClaims").list().isNotEmpty()

  /** One device the scheduler gave a claim: for its request [request], [device] of [pool] of [driver]; to watch it only when [admin], which leaves it free for others. */
  data class Given(val request: String, val driver: String, val pool: String, val device: String, val admin: Boolean = false) {
    val key: Key
      get() = Key(driver, pool, device)
  }

  /** What tells one device from another. */
  data class Key(val driver: String, val pool: String, val device: String)

  /** A ResourceClaim as read: [given] once allocated, the pods it is [reservedFor], and the [pod] it was made for from a template. */
  data class Claim(val namespace: String?, val name: String, val classes: List<String>, val given: List<Given>, val pod: String?, val reservedFor: List<String>, val allocated: Boolean)

  fun claim(obj: JsonElement): Claim {
    val requests = obj.at("spec", "devices", "requests").list()
    val allocation = obj.at("status", "allocation")
    val given =
      allocation.at("devices", "results").list().mapNotNull { g ->
        Given(g.at("request").text().orEmpty(), g.at("driver").text() ?: return@mapNotNull null, g.at("pool").text().orEmpty(), g.at("device").text() ?: return@mapNotNull null, g.at("adminAccess").text() == "true")
      }
    // v1 and v1beta2 put the class under `exactly`; a request of `firstAvailable` names several, of which
    // a result names the one it was given for ("gpu/large"): the first until then.
    val classes =
      requests
        .mapNotNull { r ->
          val choices = r.at("firstAvailable").list()
          val chosen = choices.firstOrNull { c -> given.any { it.request == "${r.at("name").text()}/${c.at("name").text()}" } } ?: choices.firstOrNull()
          r.at("exactly", "deviceClassName").text() ?: chosen.at("deviceClassName").text() ?: r.at("deviceClassName").text()
        }
        .distinct()
    val owner = obj.at("metadata", "ownerReferences").list().firstOrNull { it.at("kind").text() == "Pod" }.at("name").text()
    val reserved = obj.at("status", "reservedFor").list().filter { it.at("resource").text() == "pods" }.mapNotNull { it.at("name").text() }
    return Claim(obj.at("metadata", "namespace").text(), obj.at("metadata", "name").text().orEmpty(), classes, given, owner, reserved, allocation != null)
  }

  /**
   * The devices of [pod], a group per claim under the name the pod gives it: each device with its
   * model and the other pods that share it, or that the pod waits for one. [claims] are the
   * ResourceClaims of the pod's namespace, null when they could not be read; [slices], those of
   * its node, tell what a device is. A claim made from a template is found by the pod's status.
   */
  fun pod(pod: JsonObject, claims: List<JsonObject>?, slices: List<JsonObject>): List<DeviceGroup> {
    val own = pod.at("metadata", "name").text().orEmpty()
    val generated = pod.at("status", "resourceClaimStatuses").list().associate { it.at("name").text().orEmpty() to it.at("resourceClaimName").text() }
    val byName = claims?.associateBy { it.at("metadata", "name").text() }
    val offered = devices(slices)
    return pod.at("spec", "resourceClaims").list().map { pc ->
      val name = pc.at("name").text().orEmpty()
      val claimName = pc.at("resourceClaimName").text() ?: generated[name]
      val read = claimName?.let { byName?.get(it) }?.let(::claim)
      when {
        // A template's claim is made after the pod is; until then it has no name.
        claimName == null -> DeviceGroup(name, txt(R.string.dra_not_made), look = true)
        byName == null -> DeviceGroup(name, txt(R.string.dra_not_read))
        read == null -> DeviceGroup(name, txt(R.string.dra_missing, claimName), look = true)
        !read.allocated -> DeviceGroup(name, txt(R.string.dra_waiting), look = true, words = classes(read))
        else -> {
          val others = read.reservedFor.filter { it != own }
          val given = read.given.map { g -> Entry(g.device, joined(" \u00b7 ", txt(R.string.dra_admin).takeIf { g.admin }, offered[g.key]?.said, shared(others)), look = offered[g.key]?.tainted == true, target = ref(read)) }
          DeviceGroup(name, given(read.given.map { it.device }), words = classes(read), devices = given)
        }
      }
    }
  }

  /**
   * The devices the [pods] of a workload hold, a group per claim of [podSpec]: those of the claims
   * [claims] made for its pods from a template, or of the one they share. Null [claims] could not
   * be read.
   */
  fun workload(podSpec: JsonElement?, pods: Set<String>, claims: List<JsonObject>?): List<DeviceGroup> =
    podSpec.at("resourceClaims").list().map { pc ->
      val name = pc.at("name").text().orEmpty()
      val shared = pc.at("resourceClaimName").text()
      if (claims == null) return@map DeviceGroup(name, txt(R.string.dra_not_read))
      val read =
        claims
          .filter { c -> if (shared != null) c.at("metadata", "name").text() == shared else (c.at("metadata", "annotations") as? JsonObject)?.get(POD_CLAIM).text() == name }
          .map(::claim)
          .filter { c -> shared != null || c.pod in pods || c.reservedFor.any { it in pods } }
      val waiting = read.count { !it.allocated }
      val held = read.flatMap { c -> c.given.map { g -> Entry(g.device, c.reservedFor.filter { it in pods }.takeIf { it.isNotEmpty() }?.let { raw(it.joinToString(", ")) }, target = ref(c)) } }
      val short = if (held.isEmpty() && waiting > 0) txt(R.string.dra_waiting) else given(held.map { it.title })
      DeviceGroup(name, short, look = waiting > 0, words = joined(" \u00b7 ", read.firstOrNull()?.let(::classes), if (waiting > 0 && held.isNotEmpty()) plural(R.plurals.dra_claims_waiting, waiting, waiting) else null), devices = held.sortedWith(compareBy(NaturalOrder) { it.title }))
    }

  /**
   * The devices a node offers, a group per driver: each with its model and memory and the pods
   * that hold it. [slices] are the node's ResourceSlices; [claims] those of the cluster, null when
   * they could not be read, which leaves out who holds a device. A device in parts (a GPU offered
   * whole and cut up) draws on counters the others of its set share: it is told free only while
   * none of them is held, and a driver of such devices is given no count of those held.
   */
  fun node(slices: List<JsonObject>, claims: List<JsonObject>?): List<DeviceGroup> {
    val (watching, holding) = claims.orEmpty().map(::claim).flatMap { c -> c.given.map { it to c } }.partition { it.first.admin }
    val holders = holding.groupBy({ it.first.key }, { it.second })
    val watchers = watching.groupBy({ it.first.key }, { it.second })
    val all = devices(slices)
    val drawn = all.filterKeys { it in holders }.values.flatMap { it.counters }.toSet()
    return all.entries.groupBy { it.key.driver }.toSortedMap().map { (driver, offered) ->
      val entries =
        offered.map { (key, device) ->
          val claimed = holders[key].orEmpty()
          val pods = claimed.flatMap { it.reservedFor }
          val watched = watchers[key].orEmpty().flatMap { c -> c.reservedFor.ifEmpty { listOf(c.name) } }.distinct()
          val state =
            when {
              pods.isNotEmpty() -> txt(R.string.dra_held_by, pods.joinToString(", "))
              claimed.isNotEmpty() -> txt(R.string.dra_held_by, claimed.first().name)
              claims != null && device.counters.none { it in drawn } -> txt(R.string.dra_free)
              else -> null
            }
          val named = device.pool.takeIf { it.isNotEmpty() }?.let { row(R.string.label_dra_pool, it) }
          Entry(key.device, joined(" \u00b7 ", device.taint?.let { txt(R.string.dra_tainted, it) }, state, watched.takeIf { it.isNotEmpty() }?.let { txt(R.string.dra_watched_by, it.joinToString(", ")) }, device.said), look = device.tainted, target = (claimed.firstOrNull() ?: watchers[key]?.firstOrNull())?.let(::ref), more = listOfNotNull(named) + device.facts)
        }
      val held = offered.count { it.key in holders }
      DeviceGroup(driver, plural(R.plurals.dra_devices, entries.size, entries.size), look = entries.any { it.look }, held = held.takeIf { claims != null && offered.all { it.value.counters.isEmpty() } }, of = entries.size, devices = entries.sortedWith(compareBy(NaturalOrder) { it.title }))
    }
  }

  /** A device as its slice offers it: what it is in a few words ([said]), all it says of itself ([facts]), what taints it, and the [counters] it draws on, each a set of its pool. */
  private class Offered(val pool: String, val said: Txt?, val facts: List<Pair<Txt, Txt>>, val taint: String?, val tainted: Boolean, val counters: List<String>)

  private fun devices(slices: List<JsonObject>): Map<Key, Offered> =
    slices
      .flatMap { slice ->
        val driver = slice.at("spec", "driver").text().orEmpty()
        val pool = slice.at("spec", "pool", "name").text().orEmpty()
        slice.at("spec", "devices").list().map { d ->
          val attributes = (d.at("attributes") as? JsonObject).orEmpty().mapNotNull { (k, v) -> attribute(v)?.let { k to it } }.toMap()
          val capacity = (d.at("capacity") as? JsonObject).orEmpty().mapNotNull { (k, v) -> v.at("value").text()?.let { k to it } }.toMap()
          val model = attributes["model"] ?: attributes["productName"] ?: attributes["type"]
          val taints = d.at("taints").list()
          Key(driver, pool, d.at("name").text().orEmpty()) to
            Offered(pool, joined(", ", model?.let(::raw), capacity["memory"]?.let(::raw)), (attributes.toSortedMap() + capacity.toSortedMap()).map { (k, v) -> raw(k) to raw(v) }, taints.firstNotNullOfOrNull { it.at("key").text() }, taints.isNotEmpty(), d.at("consumesCounters").list().mapNotNull { c -> c.at("counterSet").text()?.let { "$driver/$pool/$it" } })
        }
      }
      .toMap()

  private fun ref(c: Claim) = Ref(CLAIM, c.namespace, c.name, GROUP)

  /** The device alone, or how many there are. */
  private fun given(devices: List<String>): Txt = if (devices.size == 1) raw(devices.single()) else if (devices.isEmpty()) txt(R.string.dra_none) else plural(R.plurals.dra_devices, devices.size, devices.size)

  private fun classes(c: Claim): Txt? = c.classes.takeIf { it.isNotEmpty() }?.let { txt(R.string.dra_class, it.joinToString(", ")) }

  private fun shared(others: List<String>): Txt? =
    when {
      others.isEmpty() -> null
      others.size <= NAMED -> txt(R.string.dra_shared, others.joinToString(", "))
      else -> txt(R.string.dra_shared_more, others.take(NAMED).joinToString(", "), others.size - NAMED)
    }

  /** An attribute's value, whichever of its typed fields holds it. */
  private fun attribute(v: JsonElement): String? = listOf("string", "int", "bool", "version").firstNotNullOfOrNull { v.at(it).text() }

  /** The annotation of a claim made from a template: the name the pod gives it. */
  private const val POD_CLAIM = "resource.kubernetes.io/pod-claim-name"

  /** How many of the pods that share a device are named. */
  private const val NAMED = 3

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
