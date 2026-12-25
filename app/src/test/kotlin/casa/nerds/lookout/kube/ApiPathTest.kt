package casa.nerds.lookout.kube

import casa.nerds.lookout.text.MainSources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiPathTest {
  private val server = "https://rancher.example.com/k8s/clusters/c-1"

  @Test
  fun anAddressIsThePathAsItReads() {
    for (path in
      listOf(
        "/api/v1/namespaces/shop/pods/web?fieldManager=lookout&dryRun=All",
        "/api/v1/namespaces/shop/services/https:metrics:9090/proxy/api/v1/label/a%2Fb/values",
        "/api/v1/nodes/ip-10-0-0-1.example.com/proxy/stats/summary",
        "/apis/example.com/v1/things/..web",
        "/api/v1/pods?fieldSelector=metadata.name%3D..%23",
      )) assertEquals(server + path, ApiPath.url(server, path).toString())
  }

  @Test
  fun aNameThatLeadsElsewhereIsRefused() {
    for (name in listOf("../../configmaps/web", "..", ".", "web/..", "%2e%2E/web", "..%2Fweb", "..\\web", ".\t./web", ".%\t2e/web", "%2\ne./web", ".. ", "web#", "web?a#")) {
      val refused = runCatching { ApiPath.url(server, "/api/v1/namespaces/shop/pods/$name") }.exceptionOrNull()
      assertTrue("$name: $refused", refused is ApiPathException)
    }
  }

  @Test
  fun aNameIsOneSegment() {
    for (name in listOf("web#", "web?a=b", "web/status")) {
      val url = ApiPath.url(server, "/api/v1/namespaces/shop/pods/" + ApiPath.segment(name) + "?dryRun=All")
      assertEquals(name, url.pathSegments.last())
      assertEquals("All", url.queryParameter("dryRun"))
    }
  }

  @Test
  fun everyRequestToAnApiServerIsBuiltHere() {
    val own = Regex("""(?<!ApiPath)\.url\((server\b|"\${'$'}server\b)""")
    assertEquals(emptyList<String>(), MainSources.kotlin.filter { (_, source) -> own.containsMatchIn(source) }.keys.toList())
  }
}
