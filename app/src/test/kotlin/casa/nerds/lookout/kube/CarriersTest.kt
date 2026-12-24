package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CarriersTest {

  private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

  private fun carrier(kind: String, name: String, vararg values: String) = Carrier(IndexedObject(kind, "shop", name), values.toList())

  private fun found(carriers: List<Carrier>, what: Carried, asked: String) = Carriers.find(carriers, what, asked).map { it.obj.name to it.via }

  @Test
  fun aUrlIsReadAsItsHost() {
    listOf("https://shop.example.com/cart?id=3#top", "http://shop.example.com:8443", "https://me@shop.example.com", "shop.example.com.", "shop.example.com:443/x").forEach {
      assertEquals(it, "shop.example.com", Carriers.bare(it))
    }
    assertEquals("10.0.0.7", Carriers.bare("http://10.0.0.7:8080/healthz"))
  }

  @Test
  fun aWordIsAskedAsWhatItIsWrittenAs() {
    fun asked(word: String) = Carriers.asked(word)
    assertEquals(mapOf(Carried.HOST to "shop.example.com"), asked("https://shop.example.com/cart"))
    assertEquals(mapOf(Carried.HOST to "shop.example.com"), asked("shop.example.com:8443"))
    fun image(word: String) = mapOf(Carried.IMAGE to word, Carried.POD_IMAGE to word)
    assertEquals(image("web:1.25"), asked("web:1.25"))
    assertEquals(image("library/web"), asked("library/web"))
    assertEquals("either", mapOf(Carried.HOST to "registry.example.com") + image("registry.example.com/shop/api:v2"), asked("registry.example.com/shop/api:v2"))
    listOf("web", "web-0", "", "web.", "10.0.0.7", "10.0.0.7:8080", "10.0.0.0/8", "two words", "redis.cache.svc", "redis.cache.svc.cluster.local").forEach { assertEquals(it, emptyMap<Carried, String>(), asked(it)) }
  }

  @Test
  fun aNameInsideTheClusterIsItsServiceAndItsPod() {
    val index = listOf(IndexedObject("Service", "db", "pg"), IndexedObject("Pod", "db", "pg-0"), IndexedObject("Service", "shop", "pg"), IndexedObject("Pod", "db", "pg"))
    fun local(word: String) = Carriers.local(word, index).map { "${it.obj.kind} ${it.obj.namespace}/${it.obj.name}" }
    listOf("pg.db.svc", "pg.db.svc.cluster.local", "pg.db.svc.cluster.local:5432", "tcp://pg.db.svc:5432").forEach { assertEquals(it, listOf("Service db/pg"), local(it)) }
    assertEquals(listOf("Pod db/pg-0", "Service db/pg"), local("pg-0.pg.db.svc.cluster.local"))
    listOf("pg.db", "pg.shop.example.com", "pg", "api.db.svc").forEach { assertEquals(it, emptyList<String>(), local(it)) }
  }

  @Test
  fun theHostsAreThoseOfTheRulesOrOfTheRoute() {
    val ingresses =
      Carriers.hosts(
        "Ingress",
        null,
        json("""{"items":[{"metadata":{"namespace":"shop","name":"web","labels":{"app":"web"}},"spec":{"rules":[{"host":"shop.example.com"},{"host":"www.example.com"},{"http":{}}]}},{"metadata":{"namespace":"shop","name":"any"},"spec":{"defaultBackend":{}}}]}"""),
      )
    assertEquals(listOf(Carrier(IndexedObject("Ingress", "shop", "web", mapOf("app" to "web")), listOf("shop.example.com", "www.example.com"))), ingresses)
    val routes = Carriers.hosts("HTTPRoute", null, json("""{"items":[{"metadata":{"namespace":"shop","name":"api"},"spec":{"hostnames":["*.example.com"]}},{"metadata":{"namespace":"shop","name":"all"},"spec":{}}]}"""))
    assertEquals(listOf("api" to listOf("*.example.com")), routes.map { it.obj.name to it.values })
  }

  @Test
  fun theImagesAreThoseTheTablePrintsOrThoseOfTheObject() {
    val table =
      json(
        """{"kind":"Table","columnDefinitions":[{"name":"Name"},{"name":"Ready"},{"name":"Images","priority":1}],"rows":[{"cells":["web","1/1","web:1.25,registry.example.com/side:2"],"object":{"metadata":{"namespace":"shop","name":"web","labels":{"app":"web"}}}}]}"""
      )
    assertEquals(listOf(Carrier(IndexedObject("Deployment", "shop", "web", mapOf("app" to "web")), listOf("web:1.25", "registry.example.com/side:2"))), Carriers.images("Deployment", table))
    val whole = json("""{"items":[{"metadata":{"namespace":"shop","name":"db"},"spec":{"template":{"spec":{"containers":[{"image":"db:17"}]}}}}]}""")
    assertEquals(listOf("db" to listOf("db:17")), Carriers.images("StatefulSet", whole).map { it.obj.name to it.values })
    val cron = json("""{"items":[{"metadata":{"namespace":"shop","name":"dump"},"spec":{"jobTemplate":{"spec":{"template":{"spec":{"containers":[{"image":"dump:3"}]}}}}}}]}""")
    assertEquals(listOf("dump" to listOf("dump:3")), Carriers.images("CronJob", cron).map { it.obj.name to it.values })
  }

  @Test
  fun anExactHostComesBeforeAWildcardAndBeforeAPart() {
    val all = listOf(carrier("Ingress", "sub", "a.shop.example.com"), carrier("HTTPRoute", "wild", "*.example.com"), carrier("Ingress", "other", "blog.example.org"), carrier("Ingress", "web", "old.example.com", "shop.example.com"))
    assertEquals(listOf("web" to "shop.example.com", "wild" to "*.example.com", "sub" to "a.shop.example.com"), found(all, Carried.HOST, "shop.example.com"))
    assertEquals("a domain lists what is under it", setOf("sub", "wild", "web"), found(all, Carried.HOST, "example.com").map { it.first }.toSet())
    assertEquals(listOf("other" to "blog.example.org"), found(all, Carried.HOST, "blog.example.org"))
  }

  @Test
  fun theWildcardOfAnIngressTakesOneNameOnlyAndThatOfARouteAny() {
    val all = listOf(carrier("Ingress", "one", "*.example.com"), carrier("HTTPRoute", "any", "*.example.com"))
    assertEquals(setOf("one", "any"), found(all, Carried.HOST, "a.example.com").map { it.first }.toSet())
    assertEquals(listOf("any"), found(all, Carried.HOST, "a.b.example.com").map { it.first })
    assertEquals("not the domain itself, which it holds as a part", 2, found(all, Carried.HOST, "example.com").size)
  }

  @Test
  fun anImageIsFoundByItsNameItsTagOrTheStartOfOne() {
    val all = listOf(carrier("Deployment", "mine", "registry.example.com/my-web:1.25"), carrier("Deployment", "tagged", "web:1.25.3"), carrier("DaemonSet", "same", "docker.io/library/web:1.25"), carrier("Deployment", "db", "db:17"))
    assertEquals(listOf("same" to "docker.io/library/web:1.25", "tagged" to "web:1.25.3", "mine" to "registry.example.com/my-web:1.25"), found(all, Carried.IMAGE, "web:1.25"))
    assertEquals("the registry left out by one is that of the other", listOf("same", "tagged"), found(all, Carried.IMAGE, "docker.io/library/web:1.25").map { it.first }.take(2))
    assertEquals(emptyList<Any>(), found(all, Carried.IMAGE, "web:1.26"))
  }

  /** A cluster that answers [lists] by path; any other list is refused. */
  private fun kube(lists: Map<String, String>): Pair<FakeServer, KubeClient> {
    val server = FakeServer()
    server.dispatcher = { request ->
      lists[request.url.encodedPath]?.let { MockResponse(body = it) } ?: MockResponse(code = 403, body = """{"kind":"Status","code":403,"reason":"Forbidden","message":"no"}""")
    }
    return server to KubeClient(server.url("").toString().trimEnd('/'), server.client)
  }

  @Test
  fun aKindThatIsNotServedIsNotAskedAndARefusedOneIsLeftOut() = runBlocking {
    val (server, kube) = kube(mapOf("/apis/networking.k8s.io/v1/ingresses" to """{"items":[{"metadata":{"namespace":"shop","name":"web"},"spec":{"rules":[{"host":"shop.example.com"}]}}]}"""))
    val read = Carriers.read(Carried.HOST, kube) { _, kind -> "v1".takeIf { kind == "HTTPRoute" } }
    assertEquals(listOf("web"), read.map { it.obj.name })
    val paths = generateSequence { runCatching { server.takeRequest() }.getOrNull() }.map { it.url.encodedPath }.toList()
    assertEquals(true, "/apis/gateway.networking.k8s.io/v1/httproutes" in paths)
    assertEquals(false, paths.any { "grpcroutes" in it })
  }

  @Test
  fun aSearchNoKindMayAnswerSaysSo() {
    val (_, kube) = kube(emptyMap())
    assertThrows(ListRefusedException::class.java) { runBlocking { Carriers.read(Carried.IMAGE, kube) { _, _ -> null } } }
  }
}
