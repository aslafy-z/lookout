package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.AdmissionPages
import casa.nerds.lookout.kube.ApiServices
import casa.nerds.lookout.kube.Autoscalers
import casa.nerds.lookout.kube.Bindings
import casa.nerds.lookout.kube.Budgets
import casa.nerds.lookout.kube.ClusterPages
import casa.nerds.lookout.kube.ConditionReadings
import casa.nerds.lookout.kube.CsiNodes
import casa.nerds.lookout.kube.EndpointSlices
import casa.nerds.lookout.kube.GatewayPages
import casa.nerds.lookout.kube.GatewayReads
import casa.nerds.lookout.kube.HeldKinds
import casa.nerds.lookout.kube.IngressPages
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KindPages
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.Leases
import casa.nerds.lookout.kube.Namespaces
import casa.nerds.lookout.kube.NetworkPolicies
import casa.nerds.lookout.kube.NetworkPolicyPages
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.ObjectStates
import casa.nerds.lookout.kube.PersistentVolumes
import casa.nerds.lookout.kube.PlainFields
import casa.nerds.lookout.kube.PodDeletion
import casa.nerds.lookout.kube.PodTrouble
import casa.nerds.lookout.kube.Rollouts
import casa.nerds.lookout.kube.SigningRequests
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.VolumeSnapshots
import casa.nerds.lookout.testing.FakeServer
import java.io.File
import java.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The page of an object that lacks a field, or holds it empty, as before its controller has written
 * its status: it says what it can. Each kind with a designed page is opened bare, then one object of
 * each kind of the demo and of the test data without each of its fields in turn, or with that field
 * empty. Nothing else of the cluster can be read. What Now reads of an integration holds the same
 * way: one object that lacks a field neither stops the read nor is left out of it.
 */
class SparsePagesTest {
  private val server = FakeServer().apply { dispatcher = { MockResponse(code = 404, body = """{"kind":"Status","code":404}""") } }
  private val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
  private val versions: VersionOf = { group, kind -> KnownVersions.of(group, kind)?.versions?.first() }
  private val now = Instant.parse("2026-12-25T00:00:00Z")

  /** Objects of [group] that say next to nothing. */
  private fun bare(group: String): List<JsonObject> =
    listOfNotNull(
        "{}",
        """{"spec":{},"status":{}}""",
        """{"spec":null,"status":null}""",
        """{"status":{"conditions":[]}}""",
        """{"status":{"conditions":[{}]}}""",
        """{"status":{"conditions":null}}""",
        // What tells a resource a provider of Crossplane manages, whatever its kind.
        """{"spec":{"forProvider":{},"providerConfigRef":{}}}""".takeIf { group.endsWith("crossplane.io") },
      )
      .map { JsonObject(parsed(it) + ("metadata" to parsed("""{"namespace":"shop","name":"web"}"""))) }

  @Test
  fun aBareObjectOfEachKindOpens() {
    val broken = Broken()
    for (known in KnownVersions.all) for (obj in bare(known.group)) open(known.group, known.kind, obj)?.let { broken.add(it, "${known.kind}.${known.group} $obj") }
    assertEquals("", broken.toString())
  }

  /** A kind Lookout knows whose page this test does not draw would pass the others unseen. */
  @Test
  fun eachKnownKindIsDrawnHere() {
    val objects = samples()
    val undrawn = KnownVersions.all.filterNot { known -> (listOfNotNull(objects[known.group to known.kind]) + bare(known.group)).any { draw(known.group, known.kind, it) } }.map { it.kind }
    assertEquals(PLAIN, undrawn.toSet())
  }

  @Test
  fun anObjectOpensWithoutAnyOneOfItsFields() {
    val objects = samples()
    assertTrue("${objects.size} kinds", objects.size > 60)
    val broken = Broken()
    for ((id, obj) in objects) {
      val (group, kind) = id
      for (path in places(obj)) for (value in lessThan(obj, path)) {
        open(group, kind, put(obj, path, value) as JsonObject)?.let { broken.add(it, "$kind.$group ${path.joinToString("/")} = $value") }
      }
    }
    assertEquals("", broken.toString())
  }

  /** A value no schema refuses: the zero time of Go, a count past an Int, a number for an IntOrString, a text of another language. */
  @Test
  fun anObjectOpensWithAnyOneOfItsValuesStrange() {
    val broken = Broken()
    for ((id, obj) in samples()) {
      val (group, kind) = id
      for (path in places(obj)) for (value in strange(at(obj, path))) {
        open(group, kind, put(obj, path, value) as JsonObject)?.takeIf { it !is SerializationException }?.let { broken.add(it, "$kind.$group ${path.joinToString("/")} = $value") }
      }
    }
    assertEquals("", broken.toString())
  }

  @Test
  fun whatNowReadsHoldsWithoutAnyOneOfItsFields() {
    val (broken, leftOut) = nowWith { obj, path -> lessThan(obj, path).filter { it == null || it is JsonNull } }
    assertEquals("what stops a read, then what is left out of one for a field its controller may not have written", "\n", "$broken\n${leftOut.joinToString("\n")}")
  }

  @Test
  fun whatNowReadsHoldsWithAnyOneOfItsValuesStrange() {
    val (broken) = nowWith(refused = { it is SerializationException }) { obj, path -> strange(at(obj, path)) }
    assertEquals("what stops a read", "", broken.toString())
  }

  /**
   * What stops a read of Now, then what is left out of one, when an object has at a place one of the
   * [values], null for none. What is [refused] is left aside: the schema of the kind has no such value.
   */
  private fun nowWith(refused: (Throwable) -> Boolean = { false }, values: (JsonObject, List<String>) -> List<JsonElement?>): Pair<Broken, Set<String>> {
    val objects = samples()
    val listed = objects.entries.associate { (id, obj) -> listOfKind(id.first, id.second) to obj }
    var changed: Pair<String, JsonElement>? = null
    val cluster =
      FakeServer().apply {
        dispatcher = { request ->
          val parts = request.url.pathSegments
          val path = if (parts.firstOrNull() == "apis") "${parts.getOrNull(1)}/${parts.last()}" else "/${parts.last()}"
          val held = changed?.takeIf { it.first == path }?.second ?: listed[path]
          when {
            "authorization.k8s.io" in parts -> MockResponse(body = """{"status":{"allowed":true}}""")
            held != null -> MockResponse(body = """{"items":[$held]}""")
            else -> MockResponse(code = 404, body = """{"kind":"Status","code":404}""")
          }
        }
      }
    val client = KubeClient(cluster.url("").toString().trimEnd('/'), cluster.client)
    val broken = Broken()
    val leftOut = sortedSetOf<String>()
    for (module in IntegrationModules.all) for (known in module.known) {
      val obj = objects[known.group to known.kind] ?: continue
      changed = null
      val before = runCatching { read(module, client) }.getOrNull()?.unread ?: 0
      for (path in places(obj)) for (value in values(obj, path)) {
        changed = listOfKind(known.group, known.kind) to put(obj, path, value)
        val told = runCatching { read(module, client) }
        val what = "${known.kind}.${known.group} ${path.joinToString("/")}"
        told.exceptionOrNull()?.takeIf { !refused(it) }?.let { broken.add(it, "$what = $value") }
        if (path.first() != "spec" && (told.getOrNull()?.unread ?: 0) > before) leftOut += "$what${if (value == null) "" else " null"}"
      }
    }
    return broken to leftOut
  }

  private fun <R> read(module: IntegrationModule<R>, client: KubeClient): ModuleRead =
    runBlocking { withTimeout(10_000) { ModuleRead.of(module, module.read(client, versions), now) } }.also { val _ = it.runsAhead(now) }

  /** Where the list of a [kind] of [group] is asked: the group and the plural Kubernetes gives it. */
  private fun listOfKind(group: String, kind: String): String {
    val name = kind.lowercase()
    return "$group/" + if (name.endsWith("y") && name.dropLast(1).last() !in "aeiou") name.dropLast(1) + "ies" else if (name.endsWith("s")) name + "es" else name + "s"
  }

  /** What stops the page of [obj], null when it opens. */
  private fun open(group: String, kind: String, obj: JsonObject): Throwable? = runCatching { draw(group, kind, obj) }.exceptionOrNull()

  /** Draws [obj] as its page does; whether Lookout has a page of its own for the [kind]. */
  private fun draw(group: String, kind: String, obj: JsonObject): Boolean {
    ObjectFacts.general(obj, now)
    ObjectFacts.controller(obj)
    ObjectFacts.labels(obj)
    ObjectFacts.annotations(obj)
    ConditionReadings.of(ObjectFacts.conditions(obj))
    ObjectStates.custom(obj)
    PlainFields.page(obj)
    val meta = obj["metadata"] as? JsonObject
    val of = PageObject(group, kind, meta.text("namespace"), meta.text("name").orEmpty()) { obj }
    return runBlocking {
      withTimeout(10_000) { listOfNotNull(builtIn(group, kind, obj), shared(group, kind, obj), DesignedObjects.of(group, kind, obj), IntegrationModules.page(of, kube, versions)).isNotEmpty() }
    }
  }

  /** The kinds every cluster has, each by its own reading. */
  private suspend fun builtIn(group: String, kind: String, obj: JsonObject): Any? {
    if (group == "apps") Rollouts.of(kind, obj)
    return when (group to kind) {
      "" to "Pod" -> {
        val pod = KubeClient.json.decodeFromJsonElement(KubePod.serializer(), obj)
        listOf(KindPages.podContainers(obj, pod), PodTrouble.of(pod, emptyList()), PodDeletion.said(pod, now), ObjectStates.pod(pod, emptyList(), now))
      }
      "apps" to "Deployment", "apps" to "StatefulSet", "apps" to "DaemonSet" -> KindPages.workload(obj, kind, now = now)
      "apps" to "ReplicaSet" -> KindPages.replicaSet(obj)
      "batch" to "Job" -> KindPages.job(obj, now)
      "batch" to "CronJob" -> KindPages.cronJob(obj, emptyList(), now)
      "autoscaling" to "HorizontalPodAutoscaler" -> listOf(Autoscalers.page(obj, now), Autoscalers.hold(obj))
      "policy" to "PodDisruptionBudget" -> Budgets.page(obj, emptyList())
      "networking.k8s.io" to "Ingress" -> IngressPages.page(obj, IngressPages.related(kube, obj, versions), now)
      "" to "Namespace" -> Namespaces.page(obj, null, HeldKinds(), emptyList())
      "" to "ServiceAccount" -> Bindings.account(obj, Bindings.everywhere(kube, "shop"), null, null)
      "" to "Node" -> KindPages.node(obj)
      "" to "PersistentVolumeClaim" -> KindPages.pvc(obj, emptyList())
      "" to "ConfigMap" -> KindPages.configMap(obj)
      "" to "Secret" -> KindPages.secret(obj, now)
      "" to "Service" -> listOf(ObjectFacts.service(obj), ObjectFacts.serviceUrls(obj))
      else -> null
    }
  }

  /** The other kinds of Kubernetes, and those several products share. */
  private suspend fun shared(group: String, kind: String, obj: JsonObject): KindPage? {
    val policy = NetworkPolicies.read(group, kind, obj)
    return when {
      policy != null -> NetworkPolicyPages.page(policy, Result.success(emptyList()), emptyMap())
      group == EndpointSlices.GROUP && kind == "EndpointSlice" -> EndpointSlices.page(obj)
      group == Leases.GROUP && kind == Leases.KIND -> Leases.read(kube, obj, now)
      group == SigningRequests.GROUP && kind == SigningRequests.KIND -> SigningRequests.page(kube, obj, now)
      group == ApiServices.GROUP && kind == ApiServices.KIND -> ApiServices.page(kube, obj, now)
      group == CsiNodes.GROUP && kind == CsiNodes.KIND -> CsiNodes.read(kube, obj)
      group == "" && kind == "PersistentVolume" -> PersistentVolumes.read(kube, obj, now)
      group == VolumeSnapshots.GROUP && kind == "VolumeSnapshot" -> VolumeSnapshots.read(kube, obj)
      group == GatewayPages.GROUP -> GatewayPages.of(kind, obj, GatewayReads.related(kube, kind, obj, versions))
      AdmissionPages.designs(group, kind) -> AdmissionPages.of(kind, obj, null, null)
      else -> ClusterPages.of(group, kind, obj)
    }
  }

  /** What broke, by the line of Lookout it broke on, with the first object that did. */
  private class Broken {
    private val found = LinkedHashMap<String, String>()

    fun add(e: Throwable, what: String) {
      val line = e.stackTrace.firstOrNull { it.className.startsWith("casa.nerds.lookout") && "Test" !in it.className }
      found.putIfAbsent("${e::class.simpleName} at $line", "$what (${e.message?.take(120)})")
    }

    override fun toString(): String = found.entries.joinToString("\n") { "${it.key}: ${it.value}" }
  }

  /** One object of each kind, the one that says the most, by its group and kind. */
  private fun samples(): Map<Pair<String, String>, JsonObject> {
    val best = LinkedHashMap<Pair<String, String>, JsonObject>()
    fun walk(held: JsonElement) {
      when (held) {
        is JsonArray -> held.forEach(::walk)
        is JsonObject -> {
          val kind = held.text("kind")
          if (kind != null && held["metadata"] is JsonObject && "items" !in held) {
            val id = held.text("apiVersion").orEmpty().substringBeforeLast('/', "") to kind
            val size = held.toString().length
            if (size < LARGEST && size > (best[id]?.toString()?.length ?: 0)) best[id] = held
          } else held.values.forEach(::walk)
        }
        else -> Unit
      }
    }
    val files = listOf(File("src/main/assets/demo/cluster.json")) + File("src/test/resources").walk().filter { it.extension == "json" }
    files.forEach { file -> runCatching { KubeClient.json.parseToJsonElement(file.readText()) }.getOrNull()?.let(::walk) }
    return best
  }

  /** Every place of [doc] but its name and namespace; the first item stands for a list. */
  private fun places(doc: JsonElement, at: List<String> = emptyList()): List<List<String>> =
    when (doc) {
      is JsonObject -> doc.flatMap { (key, value) -> listOf(at + key) + places(value, at + key) }
      is JsonArray -> if (doc.isEmpty()) emptyList() else listOf(at + "0") + places(doc[0], at + "0")
      else -> emptyList()
    }.filter { it != listOf("metadata") && it != listOf("metadata", "name") && it != listOf("metadata", "namespace") && it.size <= DEEPEST }

  /**
   * What stands at [path] of an object that lacks it: nothing, or an empty value, which Go writes as
   * null for a list, a map or a struct behind a pointer. An API server takes no null in a list.
   */
  private fun lessThan(obj: JsonObject, path: List<String>): List<JsonElement?> =
    when (val value = at(obj, path)) {
      is JsonObject -> if (path.last() == "0") listOf(null, JsonObject(emptyMap())) else listOf(null, JsonObject(emptyMap()), JsonNull)
      is JsonArray -> listOf(null, JsonArray(emptyList()), JsonNull)
      is JsonPrimitive -> if (value.isString) listOf(null, JsonPrimitive("")) else listOf(null)
    }

  private fun strange(value: JsonElement): List<JsonElement> =
    when {
      value !is JsonPrimitive || value is JsonNull -> emptyList()
      !value.isString -> if (value.booleanOrNull != null) emptyList() else listOf(-1, 0, Int.MAX_VALUE, Long.MAX_VALUE).map { JsonPrimitive(it) } + JsonPrimitive("25%")
      runCatching { Instant.parse(value.content) }.isSuccess -> listOf("0001-01-01T00:00:00Z", "9999-12-31T23:59:59Z", "yesterday").map { JsonPrimitive(it) }
      else -> listOf(JsonPrimitive("%1\$s / é ? \n\\"), JsonPrimitive("-"), JsonPrimitive("99999999999999999999Gi"), JsonPrimitive(8080))
    }

  private fun at(doc: JsonElement, path: List<String>): JsonElement = path.fold(doc) { held, key -> if (held is JsonArray) held[key.toInt()] else (held as JsonObject).getValue(key) }

  /** [doc] with [value] at [path], or without what is there. */
  private fun put(doc: JsonElement, path: List<String>, value: JsonElement?): JsonElement {
    val key = path.first()
    fun next(held: JsonElement) = if (path.size == 1) value else put(held, path.drop(1), value)
    return when (doc) {
      is JsonObject -> next(doc.getValue(key)).let { JsonObject(if (it == null) doc - key else doc + (key to it)) }
      is JsonArray -> JsonArray(doc.flatMapIndexed { i, held -> if (i == key.toInt()) listOfNotNull(next(held)) else listOf(held) })
      else -> error("nothing under $path")
    }
  }

  private fun parsed(text: String): JsonObject = KubeClient.json.parseToJsonElement(text) as JsonObject

  private fun JsonObject?.text(key: String): String? = (this?.get(key) as? JsonPrimitive)?.contentOrNull

  private companion object {
    /** What Lookout asks Velero through, gone once answered, and what tells who announces an address, read for the page of its Service: their own page is that of any kind. So is that of an Experiment of Argo Rollouts. */
    val PLAIN = setOf("Replica", "Engine", "BackupVolume", "DeleteBackupRequest", "DownloadRequest", "ServerStatusRequest", "CiliumL2AnnouncementPolicy", "ServiceL2Status", "TLSStore", "ServersTransport", "ServersTransportTCP", "Experiment")

    /** Past this an object is mostly data: a CRD, a dashboard. */
    const val LARGEST = 20_000

    /** How deep a field is taken out: what a page reads is not far down. */
    const val DEEPEST = 7
  }
}
