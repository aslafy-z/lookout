package casa.nerds.lookout.kube

import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The kinds of an API server without aggregated discovery, asked group by group. */
class DiscoverKindsTest {
  private fun list(group: String, kind: String) = """{"groupVersion":"$group/v1","resources":[{"name":"${kind.lowercase()}s","kind":"$kind","namespaced":true,"verbs":["get","list"]}]}"""

  private fun group(name: String) = """{"name":"$name","versions":[{"groupVersion":"$name/v1","version":"v1"}],"preferredVersion":{"groupVersion":"$name/v1","version":"v1"}}"""

  /** The kinds found when the read of the group `b.io` ends in [b]. */
  private fun kinds(b: () -> Pair<Int, String>): List<String> {
    val http =
      OkHttpClient.Builder()
        .addInterceptor { chain ->
          val (code, body) =
            when (val path = chain.request().url.encodedPath) {
              "/api" -> 200 to """{"kind":"APIVersions","versions":["v1"]}"""
              "/api/v1" -> 200 to """{"groupVersion":"v1","resources":[{"name":"pods","kind":"Pod","namespaced":true,"verbs":["get","list"]}]}"""
              "/apis" -> 200 to """{"kind":"APIGroupList","groups":[${group("a.io")},${group("b.io")}]}"""
              "/apis/a.io/v1" -> 200 to list("a.io", "Alpha")
              "/apis/b.io/v1" -> b()
              else -> error(path)
            }
          Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("").body(body.toResponseBody()).build()
        }
        .build()
    return runBlocking { KubeClient("http://api.test", http).discoverKinds() }.map { it.kind }
  }

  @Test
  fun aGroupWhoseServerIsDownIsLeftOut() {
    assertEquals(listOf("Pod", "Alpha", "Beta"), kinds { 200 to list("b.io", "Beta") })
    assertEquals(listOf("Pod", "Alpha"), kinds { 503 to "service unavailable" })
    assertEquals(listOf("Pod", "Alpha"), kinds { throw SocketTimeoutException("timeout") })
  }

  @Test
  fun aConnectionLostOnTheWayIsNoClusterWithoutTheGroup() {
    assertTrue(runCatching { kinds { throw IOException("connection reset") } }.exceptionOrNull() is IOException)
  }
}
