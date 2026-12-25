package casa.nerds.lookout.integrations

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The messages are those of Argo CD's sync: of `setRunningPhase` since 3.4, of `runTasks` from 2.14 to 3.3. */
class ArgoApprovalsTest {

  private val json = Json { ignoreUnknownKeys = true }

  private val started = "2026-12-08T15:00:00Z"

  private fun syncing(message: String, approved: String? = null, phase: String = "Running") =
    json.decodeFromString(
      ArgoApp.serializer(),
      """{"metadata":{"name":"shop"${approved?.let { ""","annotations":{"${ArgoApprovals.APPROVED}":"$it"}""" }.orEmpty()}},
        "status":{"operationState":{"phase":"$phase","startedAt":"$started","message":"$message"}}}""",
    )

  private fun deleted(asks: Boolean = true, finalizer: String = ArgoDeletes.FINALIZER, approved: String? = null) =
    json.decodeFromString(
      ArgoApp.serializer(),
      """{"metadata":{"name":"shop","deletionTimestamp":"$started","finalizers":["$finalizer"]${approved?.let { ""","annotations":{"${ArgoApprovals.APPROVED}":"$it"}""" }.orEmpty()}},
        "status":{"resources":[{"kind":"ConfigMap","name":"a"},{"kind":"PersistentVolumeClaim","name":"data","requiresDeletionConfirmation":$asks}]}}""",
    )

  private val one = "waiting for pruning confirmation of apps/Deployment/web"

  @Test
  fun aSyncThatAsksBeforeItPrunesNamesTheObjects() {
    fun said(message: String) = ArgoApprovals.asked(syncing(message))?.let { ArgoApprovals.said(it).en() }
    assertEquals("The sync waits for approval to delete deploy/web", said(one))
    assertEquals("The sync waits for approval to delete deploy/web and 2 more", said("$one and 2 more resources"))
    assertEquals("a kind of the core API has no group", "The sync waits for approval to delete pvc/data", said("waiting for pruning confirmation of /PersistentVolumeClaim/data"))
    assertEquals("the words up to 3.3", "The sync waits for approval to delete deploy/web and 2 more", said("Waiting for pruning confirmation of apps/v1/Deployment/web and 2 more resources"))
    assertEquals("a kind of the core API there", "The sync waits for approval to delete pvc/data", said("Waiting for pruning confirmation of v1/PersistentVolumeClaim/data"))
    assertEquals("other words are told as they are", "The sync waits for approval to delete all of it", said("waiting for pruning confirmation of all of it"))
    assertNull(said("waiting for healthy state of apps/Deployment/web"))
    assertNull("it ended", ArgoApprovals.asked(syncing(one, phase = "Failed")))
  }

  @Test
  fun anApprovalOfTheStartOrLaterIsTaken() {
    assertNull(ArgoApprovals.asked(syncing(one, approved = started)))
    assertNull("as Argo CD's own page writes it", ArgoApprovals.asked(syncing(one, approved = "2026-12-08T15:04:05.123Z")))
    assertNull("in another time zone", ArgoApprovals.asked(syncing(one, approved = "2026-12-08T16:30:00+01:00")))
    assertEquals("the approval of an earlier sync", started, ArgoApprovals.asked(syncing(one, approved = "2026-12-08T14:59:59Z"))?.since)
    assertEquals("not a time", started, ArgoApprovals.asked(syncing(one, approved = "yes"))?.since)
  }

  @Test
  fun aDeletionWaitsOnTheObjectsThatAskForIt() {
    assertEquals(ArgoApproval.Deletion(started), ArgoApprovals.asked(deleted()))
    assertEquals("Its deletion waits for approval", ArgoApprovals.said(ArgoApproval.Deletion(started)).en())
    assertEquals(ArgoApproval.Deletion(started), ArgoApprovals.asked(deleted(finalizer = "${ArgoDeletes.FINALIZER}/background")))
    assertNull("no object asks", ArgoApprovals.asked(deleted(asks = false)))
    assertNull("what it deployed stays", ArgoApprovals.asked(deleted(finalizer = "example.com/other")))
    assertNull("approved", ArgoApprovals.asked(deleted(approved = started)))
  }
}
