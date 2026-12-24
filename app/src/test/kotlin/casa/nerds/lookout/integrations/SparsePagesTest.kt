package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.ConditionReadings
import casa.nerds.lookout.kube.KindPages
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.ObjectStates
import casa.nerds.lookout.kube.Rollouts
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.testing.FakeServer
import java.io.File
import java.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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

  @Test
  fun aBareObjectOfEachKindOpens() {
    val shapes =
      listOf("{}", """{"spec":{},"status":{}}""", """{"spec":null,"status":null}""", """{"status":{"conditions":[]}}""", """{"status":{"conditions":[{}]}}""", """{"status":{"conditions":null}}""").map(::parsed)
    val broken = Broken()
    for (known in KnownVersions.all) for (shape in shapes) {
      open(known.group, known.kind, JsonObject(shape + ("metadata" to parsed("""{"namespace":"shop","name":"web"}"""))))?.let { broken.add(it, "${known.kind}.${known.group} $shape") }
    }
    assertEquals("", broken.toString())
  }

  @Test
  fun anObjectOpensWithoutAnyOneOfItsFields() {
    val objects = samples()
    assertTrue("${objects.size} kinds", objects.size > 60)
    val broken = Broken()
    for ((id, obj) in objects) {
      val (group, kind) = id
      for (path in places(obj)) for (value in lessThan(at(obj, path))) {
        open(group, kind, put(obj, path, value) as JsonObject)?.let { broken.add(it, "$kind.$group ${path.joinToString("/")} = $value") }
      }
    }
    assertEquals("", broken.toString())
  }

  @Test
  fun whatNowReadsHoldsWithoutAnyOneOfItsFields() {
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
      for (path in places(obj)) for (value in listOf(null, JsonNull)) {
        changed = listOfKind(known.group, known.kind) to put(obj, path, value)
        val told = runCatching { read(module, client) }
        val what = "${known.kind}.${known.group} ${path.joinToString("/")}"
        told.exceptionOrNull()?.let { broken.add(it, "$what = $value") }
        if (path.first() != "spec" && (told.getOrNull()?.unread ?: 0) > before) leftOut += "$what${if (value == null) "" else " null"}"
      }
    }
    assertEquals("", broken.toString())
    assertEquals("left out of the list for a field its controller may not have written", "", leftOut.joinToString("\n"))
  }

  private fun <R> read(module: IntegrationModule<R>, client: KubeClient): ModuleRead =
    runBlocking { withTimeout(10_000) { ModuleRead.of(module, module.read(client, versions), now) } }.also { val _ = it.runsAhead(now) }

  /** Where the list of a [kind] of [group] is asked: the group and the plural Kubernetes gives it. */
  private fun listOfKind(group: String, kind: String): String {
    val name = kind.lowercase()
    return "$group/" + if (name.endsWith("y") && name.dropLast(1).last() !in "aeiou") name.dropLast(1) + "ies" else if (name.endsWith("s")) name + "es" else name + "s"
  }

  /** What stops the page of [obj], null when it opens. */
  private fun open(group: String, kind: String, obj: JsonObject): Throwable? =
    runCatching {
        ObjectFacts.general(obj, now)
        ObjectFacts.controller(obj)
        ObjectFacts.labels(obj)
        ObjectFacts.annotations(obj)
        ConditionReadings.of(ObjectFacts.conditions(obj))
        ObjectStates.custom(obj)
        if (group == "" || group == "apps" || group == "batch") builtIn(kind, obj)
        val meta = obj["metadata"] as? JsonObject
        val of = PageObject(group, kind, meta.text("namespace"), meta.text("name").orEmpty()) { obj }
        runBlocking { withTimeout(10_000) { IntegrationModules.page(of, kube, versions) } }
      }
      .exceptionOrNull()

  private fun builtIn(kind: String, obj: JsonObject) {
    Rollouts.of(kind, obj)
    when (kind) {
      "Deployment", "StatefulSet", "DaemonSet" -> KindPages.workload(obj, kind, now = now)
      "ReplicaSet" -> KindPages.replicaSet(obj)
      "Job" -> KindPages.job(obj, now)
      "CronJob" -> KindPages.cronJob(obj, emptyList(), now)
      "Node" -> KindPages.node(obj)
      "PersistentVolumeClaim" -> KindPages.pvc(obj, emptyList())
      "ConfigMap" -> KindPages.configMap(obj)
      "Secret" -> KindPages.secret(obj, now)
      "Service" -> {
        ObjectFacts.service(obj)
        ObjectFacts.serviceUrls(obj)
      }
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

  /** What stands for [value] in an object that lacks it: nothing, or an empty one, which Go writes as null for a list or a map. */
  private fun lessThan(value: JsonElement): List<JsonElement?> =
    when (value) {
      is JsonObject -> listOf(null, JsonObject(emptyMap()), JsonNull)
      is JsonArray -> listOf(null, JsonArray(emptyList()), JsonNull)
      is JsonPrimitive -> if (value.isString) listOf(null, JsonPrimitive("")) else listOf(null)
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
    /** Past this an object is mostly data: a CRD, a dashboard. */
    const val LARGEST = 20_000

    /** How deep a field is taken out: what a page reads is not far down. */
    const val DEEPEST = 7
  }
}
