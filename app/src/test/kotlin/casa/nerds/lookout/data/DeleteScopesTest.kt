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
}
