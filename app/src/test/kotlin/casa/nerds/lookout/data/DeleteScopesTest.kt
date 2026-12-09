package casa.nerds.lookout.data

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Deletes
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.KindCount
import casa.nerds.lookout.kube.PodSummary
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeleteScopesTest {
  private val forbidden = ReadFailure(FailureKind.FORBIDDEN, txt(R.string.read_forbidden), raw("pods is forbidden"))
  private val offline = ReadFailure(FailureKind.OFFLINE, txt(R.string.read_offline), raw("no network"))

  private val deployment = MetadataIndex(listOf(IndexedObject("Deployment", "shop", "web", uid = "d1"), IndexedObject("ReplicaSet", "shop", "web-1", uid = "r1", owners = listOf("d1"))), emptyList())

  @Test
  fun podsTheCredentialsMayNotListLeaveWhatTheOtherListsTell() {
    // Credentials that may delete a Deployment but not list pods: the sheet still says its ReplicaSet goes with it.
    val index = deleteIndex(Loaded(error = forbidden), Loaded(value = deployment, fetchedAt = 1))
    assertEquals(listOf("ReplicaSet"), Deletes.owned(index!!, "d1").map { it.kind })
  }

  @Test
  fun everyOtherKindRefusedLeavesWhatThePodsTell() {
    val index = deleteIndex(Loaded(value = emptyList<PodSummary>(), fetchedAt = 1), Loaded(error = forbidden))
    assertEquals(emptyList<KindCount>(), Deletes.owned(index!!, "d1"))
  }

  @Test
  fun theSheetNamesTheKindsItCouldNotCount() {
    assertEquals(listOf("Pod", "Secret"), deleteUnlisted(Loaded(error = forbidden), Loaded(value = deployment.copy(refused = listOf("Secret")), fetchedAt = 1)))
    assertEquals(emptyList<String>(), deleteUnlisted(Loaded(error = offline), Loaded(value = deployment, fetchedAt = 1)))
  }

  @Test
  fun aListThatFailedOtherwiseLeavesTheIndexUnknown() {
    assertNull(deleteIndex(Loaded(error = offline), Loaded(value = deployment, fetchedAt = 1)))
  }

  @Test
  fun onlyARefusalIsToldAsRefusedAnotherFailureIsAFailedRead() {
    val refusal = { e: Throwable -> e is casa.nerds.lookout.kube.ListRefusedException }
    val secrets = casa.nerds.lookout.kube.ListRefusedException(casa.nerds.lookout.kube.Listed("", "secrets"))
    val index =
      metadataIndex(
        listOf("Deployment", "Secret", "HorizontalPodAutoscaler"),
        listOf(Result.success(deployment.objects.take(1)), Result.failure(secrets), Result.failure(java.net.SocketTimeoutException("timeout"))),
        refusal,
      )
    assertEquals(listOf("Secret"), index.refused)
    assertEquals(listOf("HorizontalPodAutoscaler"), index.unread)
    assertEquals(1, index.objects.size)
    // Every kind refused is an empty index; every kind failing with one failed read is that failure.
    assertEquals(listOf("Secret"), metadataIndex(listOf("Secret"), listOf(Result.failure(secrets)), refusal).refused)
    assertTrue(runCatching { metadataIndex(listOf("Secret", "Service"), listOf(Result.failure(secrets), Result.failure(java.io.IOException("HTTP 503"))), refusal) }.exceptionOrNull() is java.io.IOException)
  }

  @Test
  fun theSheetNamesOnlyTheKindsItsDeleteCouldTakeWithIt() {
    assertEquals(listOf("Pod", "ReplicaSet"), countable(namespace = false, listOf("Node", "Pod", "ReplicaSet", "Secret")))
    assertEquals(listOf("Pod", "Secret"), countable(namespace = true, listOf("Node", "Pod", "Secret")))
  }
}

