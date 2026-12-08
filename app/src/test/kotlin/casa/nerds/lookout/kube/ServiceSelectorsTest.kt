package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Test

/** A Services Table as the local kind cluster answered it (`src/test/resources/services/`), without the objects. */
class ServiceSelectorsTest {
  private val table = javaClass.getResource("/services/services-table.json")!!.readText()

  @Test
  fun eachServiceIsReadWithItsSelectorFromItsTableLine() {
    assertEquals(
      listOf(
        ServiceSelector("ext", emptyMap()),
        ServiceSelector("svc0", mapOf("app" to "svc0")),
        ServiceSelector("web", mapOf("app" to "web")),
        ServiceSelector("web-front", mapOf("app" to "web", "tier" to "front")),
      ),
      ServiceSelectors.parse(table),
    )
  }

  @Test
  fun aSelectorWithAPrefixedKeyKeepsItWhole() {
    val text = """{"columnDefinitions":[{"name":"Name"},{"name":"Selector"}],"rows":[{"cells":["api","app.kubernetes.io/name=api,app.kubernetes.io/part-of=shop"]}]}"""
    assertEquals(listOf(ServiceSelector("api", mapOf("app.kubernetes.io/name" to "api", "app.kubernetes.io/part-of" to "shop"))), ServiceSelectors.parse(text))
  }

  @Test
  fun aPlainListAnsweredInsteadOfTheTableIsReadToo() {
    val text = """{"kind":"ServiceList","apiVersion":"v1","items":[{"metadata":{"name":"web"},"spec":{"selector":{"app":"web","tier":"front"}}},{"metadata":{"name":"ext"},"spec":{"type":"ExternalName"}}]}"""
    assertEquals(listOf(ServiceSelector("web", mapOf("app" to "web", "tier" to "front")), ServiceSelector("ext", emptyMap())), ServiceSelectors.parse(text))
  }
}
