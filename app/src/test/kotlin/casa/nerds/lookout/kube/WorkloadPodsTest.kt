package casa.nerds.lookout.kube

import casa.nerds.lookout.data.FailureKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class WorkloadPodsTest {
  @Test
  fun podsThatAnswerAreTheWorkloadsPods() {
    val pod = KubePod(PodMeta(name = "web-1", namespace = "shop"))
    val read = runBlocking { WorkloadPods.read { listOf(pod) } }
    assertEquals(listOf(pod), read.pods)
    assertNull(read.refused)
  }

  @Test
  fun podsTheCredentialsMayNotListAreRefusedNotAFailedPage() {
    val read = runBlocking { WorkloadPods.read { throw KubeApiException(403, "pods is forbidden: User \"jo\" cannot list resource \"pods\" in API group \"\" in the namespace \"shop\"") } }
    assertNull("no pods are known", read.pods)
    assertEquals(FailureKind.FORBIDDEN, read.refused?.kind)
  }

  @Test
  fun anotherFailureStillFailsTheRead() {
    assertThrows(KubeApiException::class.java) { runBlocking { WorkloadPods.read { throw KubeApiException(500, "etcdserver: request timed out") } } }
    // No credentials reached the API server: the page tells that, not a role.
    assertThrows(KubeApiException::class.java) { runBlocking { WorkloadPods.read { throw KubeApiException(403, "pods is forbidden: User \"system:anonymous\" cannot list resource \"pods\"") } } }
  }

  @Test
  fun aCancelledReadStaysCancelled() {
    assertThrows(kotlinx.coroutines.CancellationException::class.java) { runBlocking { WorkloadPods.read { throw kotlinx.coroutines.CancellationException("left the page") } } }
  }

  @Test
  fun aPageWhosePodsAreAPartTellsARefusalAndAnyOtherFailure() {
    val refused = runBlocking { WorkloadPods.readOrNone { throw KubeApiException(403, "pods is forbidden: User \"jo\" cannot list resource \"pods\" in API group \"\" in the namespace \"shop\"") } }
    assertNull(refused.pods)
    assertEquals(FailureKind.FORBIDDEN, refused.refused?.kind)
    val failed = runBlocking { WorkloadPods.readOrNone { throw KubeApiException(500, "etcdserver: request timed out") } }
    assertNull("not known, which is not none", failed.pods)
    assertNotNull(failed.refused)
    assertThrows(kotlinx.coroutines.CancellationException::class.java) { runBlocking { WorkloadPods.readOrNone { throw kotlinx.coroutines.CancellationException("left the page") } } }
  }

  @Test
  fun aPageThatSaysEnoughWithoutItsPodsKeepsWhyTheyWereNotRead() {
    val failed = runBlocking { WorkloadPods.readOrFailure { throw KubeApiException(500, "etcdserver: request timed out") } }
    assertNull("not known, which is not none", failed.pods)
    assertNotNull(failed.refused)
    val refused = runBlocking { WorkloadPods.readOrFailure { throw KubeApiException(403, "pods is forbidden: User \"jo\" cannot list resource \"pods\" in API group \"\" in the namespace \"shop\"") } }
    assertEquals(FailureKind.FORBIDDEN, refused.refused?.kind)
    assertThrows(KubeApiException::class.java) { runBlocking { WorkloadPods.readOrFailure { throw KubeApiException(401, "Unauthorized") } } }
    assertThrows(kotlinx.coroutines.CancellationException::class.java) { runBlocking { WorkloadPods.readOrFailure { throw kotlinx.coroutines.CancellationException("left the page") } } }
  }

  @Test
  fun aPageWhosePodsAreAPartFailsWhenTheClusterRefusesTheCredentials() {
    // Credentials refused, or none reached the API server: the page tells that, as a workload's does, not a namespace without pods.
    assertThrows(KubeApiException::class.java) { runBlocking { WorkloadPods.readOrNone { throw KubeApiException(401, "Unauthorized") } } }
    assertThrows(KubeApiException::class.java) { runBlocking { WorkloadPods.readOrNone { throw KubeApiException(403, "pods is forbidden: User \"system:anonymous\" cannot list resource \"pods\" in API group \"\" in the namespace \"shop\"") } } }
    // A client certificate the API server refused at the handshake.
    assertThrows(javax.net.ssl.SSLHandshakeException::class.java) { runBlocking { WorkloadPods.readOrNone { throw javax.net.ssl.SSLHandshakeException("Received fatal alert: certificate_expired") } } }
  }
}
