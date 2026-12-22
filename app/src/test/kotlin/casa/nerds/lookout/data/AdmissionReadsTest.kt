package casa.nerds.lookout.data

import casa.nerds.lookout.kube.Admission
import casa.nerds.lookout.kube.AdmissionBackend
import casa.nerds.lookout.kube.AdmissionService
import casa.nerds.lookout.kube.AdmissionState
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.testing.FakeServer
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Test

/** The admission read against a cluster that refuses or drops some of its lists. */
class AdmissionReadsTest {

  private val server = FakeServer()

  private fun kube() = KubeClient(server.url("").toString().trimEnd('/'), server.client)

  /** The cluster serves the webhook configurations only, as a cluster before admission policies does. */
  private val versionOf: casa.nerds.lookout.kube.VersionOf = { _, kind -> if (kind.endsWith("WebhookConfiguration")) "v1" else null }

  private fun webhook(name: String, namespace: String, service: String) =
    """{"name": "$name", "failurePolicy": "Fail", "clientConfig": {"service": {"namespace": "$namespace", "name": "$service", "port": 443}},
       "rules": [{"apiGroups": [""], "apiVersions": ["v1"], "operations": ["CREATE"], "resources": ["configmaps"]}]}"""

  private val configurations =
    """{"items": [{"kind": "ValidatingWebhookConfiguration", "metadata": {"name": "guards"}, "webhooks": [
         ${webhook("a.lookout.dev", "ok", "svc-a")}, ${webhook("b.lookout.dev", "denied", "svc-b")}, ${webhook("c.lookout.dev", "slow", "svc-c")}]}]}"""

  private val readySlice = """{"items": [{"metadata": {"namespace": "ok", "labels": {"kubernetes.io/service-name": "svc-a"}}, "endpoints": [{"conditions": {"ready": true}}]}]}"""

  private val forbidden = MockResponse(code = 403, body = """{"kind": "Status", "code": 403, "reason": "Forbidden"}""")

  @Test
  fun aNamespaceWhoseSlicesFailLeavesItsWebhooksUnknownAndTheRestRead() = runTest {
    server.dispatcher = { r ->
      val path = r.url.encodedPath
      when {
        path.endsWith("/validatingwebhookconfigurations") -> MockResponse(body = configurations)
        path.endsWith("/mutatingwebhookconfigurations") -> forbidden
        path == "/apis/discovery.k8s.io/v1/namespaces/ok/endpointslices" -> MockResponse(body = readySlice)
        path == "/apis/discovery.k8s.io/v1/namespaces/denied/endpointslices" -> forbidden
        path == "/apis/discovery.k8s.io/v1/namespaces/slow/endpointslices" -> throw java.net.SocketTimeoutException("timeout")
        else -> throw AssertionError("unexpected ${r.target}")
      }
    }
    val read = AdmissionReads.read(kube(), versionOf)
    // A kind the credentials may not list is told; the read goes on.
    assertEquals(listOf("MutatingWebhookConfiguration"), read.unread)
    assertEquals(false, read.refused)
    assertEquals(mapOf(AdmissionService("ok", "svc-a") to AdmissionBackend(1, 1)), read.backends)
    // The refused namespace and the one that did not answer: neither down nor answering.
    assertEquals(listOf(AdmissionState.ANSWERS, AdmissionState.UNKNOWN, AdmissionState.UNKNOWN), read.checks.map { Admission.state(it, read.backends) })
  }

  @Test
  fun aServiceWithoutSlicesIsReadToTellAnExternalNameFromOneThatIsDown() = runTest {
    val hooks = listOf(webhook("ext.lookout.dev", "ok", "external"), webhook("gone.lookout.dev", "ok", "gone"), webhook("idle.lookout.dev", "ok", "idle"), webhook("hidden.lookout.dev", "ok", "hidden"))
    server.dispatcher = { r ->
      val path = r.url.encodedPath
      when {
        path.endsWith("/validatingwebhookconfigurations") -> MockResponse(body = """{"items": [{"kind": "ValidatingWebhookConfiguration", "metadata": {"name": "guards"}, "webhooks": [${hooks.joinToString()}]}]}""")
        path.endsWith("/mutatingwebhookconfigurations") -> MockResponse(body = """{"items": []}""")
        path == "/apis/discovery.k8s.io/v1/namespaces/ok/endpointslices" -> MockResponse(body = """{"items": []}""")
        path == "/api/v1/namespaces/ok/services/external" -> MockResponse(body = """{"spec": {"type": "ExternalName", "externalName": "guard.example.com"}}""")
        path == "/api/v1/namespaces/ok/services/gone" -> MockResponse(code = 404, body = """{"kind": "Status", "code": 404}""")
        path == "/api/v1/namespaces/ok/services/idle" -> MockResponse(body = """{"spec": {"type": "ClusterIP", "selector": {"app": "idle"}}}""")
        path == "/api/v1/namespaces/ok/services/hidden" -> forbidden
        else -> throw AssertionError("unexpected ${r.target}")
      }
    }
    val read = AdmissionReads.read(kube(), versionOf)
    // An ExternalName has no slices and is not down; a Service that does not exist or has no endpoint is; one that could not be read is not known.
    assertEquals(listOf(AdmissionState.EXTERNAL, AdmissionState.BLOCKS, AdmissionState.BLOCKS, AdmissionState.UNKNOWN), read.checks.map { Admission.state(it, read.backends) })
  }

  @Test
  fun everyKindTheClusterServesRefusedIsToldAsRefused() = runTest {
    server.dispatcher = { r -> if (r.url.encodedPath.endsWith("webhookconfigurations")) forbidden else throw AssertionError("unexpected ${r.target}") }
    val read = AdmissionReads.read(kube(), versionOf)
    // The policies are not served here: refusing both webhook kinds is refusing all.
    assertEquals(true, read.refused)
    assertEquals(emptyList<Any>(), read.checks)
  }
}
