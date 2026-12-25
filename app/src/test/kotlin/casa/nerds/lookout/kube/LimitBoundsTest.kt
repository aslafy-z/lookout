package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** What the check of a change says of the pods it makes when a LimitRange of their namespace refuses them. */
class LimitBoundsTest {
  private val server = FakeServer()
  private val asked = mutableListOf<String>()

  /** The namespace shop with the LimitRange bounds of [limits], where a GET of a path that ends as a key of [objects] answers its value, and a change is taken as [changed]. */
  private suspend fun check(action: WriteAction, limits: String, vararg objects: Pair<String, String>, changed: String = "{}", dryRun: Boolean = true): String? {
    asked.clear()
    server.dispatcher = { r ->
      val path = r.url.encodedPath
      asked += "${r.method} ${path.substringAfter("/shop/")}"
      when {
        path.endsWith("/namespaces/shop/limitranges") ->
          if (limits == REFUSED) MockResponse(code = 403, body = """{"message":"no"}""") else MockResponse(body = """{"items":[{"metadata":{"name":"bounds"},"spec":{"limits":[$limits]}}]}""")
        path.endsWith("/namespaces/shop/resourcequotas") -> MockResponse(body = """{"items":[]}""")
        r.method == "GET" -> MockResponse(body = objects.first { path.endsWith(it.first) }.second)
        else -> MockResponse(body = changed)
      }
    }
    return KubeWrites(server.url("").toString().trimEnd('/'), server.client).apply(action, dryRun).caution?.en()
  }

  private fun container(name: String, requests: String, limits: String) = """{"name":"$name","image":"nginx:1","resources":{"requests":{$requests},"limits":{$limits}}}"""

  private fun web(vararg containers: String, kind: String = "Deployment", labels: String = "") =
    """{"apiVersion":"apps/v1","kind":"$kind","metadata":{"name":"web","namespace":"shop","uid":"w-1","resourceVersion":"7","labels":{$labels}},
    "spec":{"replicas":4,"template":{"spec":{"containers":[${containers.joinToString(",")}]}}},"status":{"replicas":4}}"""

  private val before = web(container("web", "", ""))

  private fun held(obj: String, edit: ObjectEdit) = ObjectEdits.mark(KubeClient.json.parseToJsonElement(obj).jsonObject, edit)

  private fun edit(kinds: String = "deployments"): WriteAction.Edit {
    val image = ObjectEdit.Image("web", "nginx:2")
    return WriteAction.Edit("/apis/apps/v1/namespaces/shop/$kinds/web", "shop", "web", held(before, image), image)
  }

  /** What is said of an edit that leaves the pods with [containers] under [limits]. */
  private suspend fun edited(limits: String, vararg containers: String) = check(edit(), limits, "/web" to before, changed = web(*containers))

  @Test
  fun aContainerPastTheMostItMayHaveIsNamed() = runTest {
    val most = """{"type":"Container","max":{"memory":"1Gi"}}"""
    assertEquals(
      "LimitRange bounds refuses these pods: a container may have 1Gi of memory at most, log has 2Gi.",
      edited(most, container("web", "", """"memory":"1024Mi""""), container("log", """"memory":"1Gi"""", """"memory":"2Gi"""")),
    )
    assertEquals("a request alone", "LimitRange bounds refuses these pods: a container may have 1Gi of memory at most, web has 1.5Gi.", edited(most, container("web", """"memory":"1536Mi"""", "")))
  }

  @Test
  fun aContainerUnderTheLeastItNeedsIsNamed() = runTest {
    val least = """{"type":"Container","min":{"cpu":"100m"}}"""
    assertEquals("LimitRange bounds refuses these pods: a container needs 100m of CPU at least, web has 50m.", edited(least, container("web", """"cpu":"50m"""", """"cpu":"1"""")))
    assertNull(edited(least, container("web", """"cpu":"0.1"""", """"cpu":"1"""")))
  }

  @Test
  fun thePodIsCountedAsAWhole() = runTest {
    val one = container("web", "", """"cpu":"1"""")
    assertEquals("LimitRange bounds refuses these pods: a pod may have 1.5 of CPU at most, these have 2.", edited("""{"type":"Pod","max":{"cpu":"1500m"}}""", one, container("log", "", """"cpu":"1"""")))
    assertEquals("LimitRange bounds refuses these pods: a pod needs 2 of CPU at least, these have 1.", edited("""{"type":"Pod","min":{"cpu":"2"}}""", one))
  }

  @Test
  fun whatTheTemplateDoesNotSayIsNotGuessed() = runTest {
    // The range gives its own defaults to a container that says nothing.
    assertNull(edited("""{"type":"Container","max":{"memory":"1Gi"},"min":{"memory":"64Mi"}}""", container("web", """"cpu":"1"""", """"cpu":"2"""")))
    assertNull("the second container gets a default", edited("""{"type":"Pod","min":{"cpu":"2"}}""", container("web", "", """"cpu":"1""""), container("log", "", "")))
    assertNull("a bound on claims", edited("""{"type":"PersistentVolumeClaim","max":{"storage":"1Gi"}}""", container("web", "", """"memory":"2Gi"""")))
    assertNull("ranges that may not be listed", edited(REFUSED, container("web", "", """"memory":"2Gi"""")))
  }

  @Test
  fun everyKindThatMakesPodsIsChecked() = runTest {
    val most = """{"type":"Container","max":{"memory":"1Gi"}}"""
    val said = "LimitRange bounds refuses these pods: a container may have 1Gi of memory at most, web has 2Gi."
    val big = container("web", "", """"memory":"2Gi"""")
    assertEquals(said, check(edit("daemonsets"), most, "/web" to web(container("web", "", ""), kind = "DaemonSet"), changed = web(big, kind = "DaemonSet")))
    fun nightly(container: String) =
      """{"apiVersion":"batch/v1","kind":"CronJob","metadata":{"name":"web","namespace":"shop","resourceVersion":"7"},"spec":{"jobTemplate":{"spec":{"template":{"spec":{"containers":[$container]}}}}}}"""
    val label = ObjectEdit.Meta(annotation = false, "tier", "front")
    val night = WriteAction.Edit("/apis/batch/v1/namespaces/shop/cronjobs/web", "shop", "web", held(nightly(container("web", "", "")), label), label)
    assertEquals(said, check(night, most, "/web" to nightly(container("web", "", "")), changed = nightly(big)))
  }

  @Test
  fun aRollBackIsCheckedByThePodsOfItsRevision() = runTest {
    val most = """{"type":"Container","max":{"memory":"1Gi"}}"""
    val said = "LimitRange bounds refuses these pods: a container may have 1Gi of memory at most, web has 2Gi."
    val then = """"template":{"metadata":{},"spec":{"containers":[${container("web", "", """"memory":"2Gi"""")}]}}"""
    val replicaSet = """{"metadata":{"name":"web-1","namespace":"shop","annotations":{"deployment.kubernetes.io/revision":"1"},"ownerReferences":[{"uid":"w-1"}]},"spec":{$then}}"""
    assertEquals(said, check(WriteAction.Rollback("shop", "web", "web-1", 2, emptyList(), 1, emptyList()), most, "/web-1" to replicaSet, "/web" to before))
    val revision = """{"metadata":{"name":"web-b","namespace":"shop","ownerReferences":[{"uid":"w-1"}]},"revision":1,"data":{"spec":{$then}}}"""
    assertEquals(said, check(WriteAction.Rollback("shop", "web", "web-b", 2, emptyList(), 1, emptyList(), kind = "StatefulSet"), most, "/web-b" to revision, "/web" to before))
  }

  @Test
  fun theRangesAreReadOnlyForNewPodsAndOnlyToCheck() = runTest {
    val most = """{"type":"Container","max":{"memory":"1Gi"}}"""
    val big = container("web", "", """"memory":"2Gi"""")
    assertNull("a label starts no pod", check(edit(), most, "/web" to web(big), changed = web(big, labels = """"tier":"front"""")))
    assertFalse("GET limitranges" in asked)
    assertNull(check(edit(), most, "/web" to before, changed = web(big), dryRun = false))
    assertFalse("GET limitranges" in asked)
  }

  private companion object {
    /** Ranges that these credentials may not list. */
    const val REFUSED = "refused"
  }
}
