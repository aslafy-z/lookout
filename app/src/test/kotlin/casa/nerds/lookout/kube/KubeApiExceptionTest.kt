package casa.nerds.lookout.kube

import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KubeApiExceptionTest {

  private fun answer(body: String, vararg headers: Pair<String, String>, code: Int = 429): KubeApiException =
    Response.Builder()
      .request(Request.Builder().url("https://k8s.test/api/v1/namespaces/shop/pods/web-1/eviction").build())
      .protocol(Protocol.HTTP_1_1)
      .code(code)
      .message("Refused")
      .apply { headers.forEach { (k, v) -> header(k, v) } }
      .body(body.toResponseBody())
      .build()
      .use { KubeApiException.from(it) }

  @Test
  fun anEvictionABudgetHoldsNamesTheBudget() {
    // As the API server's eviction subresource answers when a PodDisruptionBudget allows no disruption.
    val e =
      answer(
        """{"kind":"Status","apiVersion":"v1","metadata":{},"status":"Failure","message":"Cannot evict pod as it would violate the pod's disruption budget.","reason":"TooManyRequests","details":{"causes":[{"reason":"DisruptionBudget","message":"The disruption budget web-pdb needs 2 healthy pods and has 2 currently"}]},"code":429}"""
      )
    assertEquals(429, e.code)
    assertTrue(e.budget)
    assertEquals("Cannot evict pod as it would violate the pod's disruption budget.", e.message)
  }

  @Test
  fun aBusyApiServerNamesNoBudget() {
    // API Priority and Fairness turns a request away in plain text, with Retry-After.
    val apf = answer("Too many requests, please try again later.\n", "Retry-After" to "1", "Content-Type" to "text/plain; charset=utf-8")
    assertEquals(429, apf.code)
    assertFalse(apf.budget)
    // A Status of 429 for another cause is no budget either.
    assertFalse(answer("""{"kind":"Status","apiVersion":"v1","status":"Failure","message":"too many requests","reason":"TooManyRequests","details":{"retryAfterSeconds":1},"code":429}""").budget)
  }

  @Test
  fun aNamespaceThatIsNotThereIsNamed() {
    val e = answer("""{"kind":"Status","status":"Failure","message":"namespaces \"shop\" not found","reason":"NotFound","details":{"name":"shop","kind":"namespaces"},"code":404}""", code = 404)
    assertEquals("shop" to true, e.noNamespace to e.missing)
    val pod = answer("""{"kind":"Status","status":"Failure","message":"pods \"web-1\" not found","reason":"NotFound","details":{"name":"web-1","kind":"pods"},"code":404}""", code = 404)
    assertEquals(null to true, pod.noNamespace to pod.missing)
    val path = answer("404 page not found", code = 404)
    assertEquals(null to false, path.noNamespace to path.missing)
  }
}
