package casa.nerds.lookout.ui.components

import casa.nerds.lookout.R
import casa.nerds.lookout.data.Cause
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.Presentation
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.ReadOnlyException
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Test

class OperationNoticeTest {
  private fun notice(e: Throwable, dryRun: Boolean = false) = operationNotice(e, ReadFailure.of(e), dryRun)

  @Test
  fun aChangeTheServerTurnsDownIsRejectedInItsWords() {
    val policy = KubeApiException(422, "ValidatingAdmissionPolicy 'max-replicas' denied request: at most 5 replicas")
    val n = notice(policy)
    assertEquals(Cause.REJECTED, n.cause)
    assertEquals(Tone.CRITICAL, n.tone)
    assertEquals("Change rejected", n.title.en())
    assertEquals(policy.message, n.body?.en())
    assertEquals(emptyList<Fix>(), n.fixes)
    assertEquals(Presentation.EXPANDED, n.presentation)
    assertEquals("Change rejected by the dry run", notice(policy, dryRun = true).title.en())
  }

  @Test
  fun aRoleThatMayNotChangeItIsAGrayFactWithItsAccess() {
    val n = notice(KubeApiException(403, "deployments.apps \"shop\" is forbidden: User \"viewer\" cannot patch"))
    assertEquals(Cause.DENIED, n.cause)
    assertEquals(Tone.NEUTRAL, n.tone)
    assertEquals(listOf(Fix.SEE_ACCESS), n.fixes)
    assertEquals("Not allowed", n.title.en())
  }

  @Test
  fun refusedCredentialsAreMendedOnTheClusterPage() {
    val n = notice(KubeApiException(401, "Unauthorized"))
    assertEquals(Tone.CRITICAL, n.tone)
    assertEquals(listOf(Fix.CLUSTER_SETTINGS), n.fixes)
  }

  @Test
  fun aSendWithNoAnswerMayHaveBeenAppliedAndIsCheckedAgain() {
    val n = notice(SocketTimeoutException("timeout"))
    assertEquals(Cause.FAILED, n.cause)
    assertEquals(Tone.CRITICAL, n.tone)
    assertEquals("Change not confirmed", n.title.en())
    assertEquals(listOf(Fix.RECHECK), n.fixes)
    assertEquals("timeout", n.detail?.en())
  }

  @Test
  fun aCheckWithNoAnswerIsAskedAgainNotRefused() {
    val n = notice(SocketTimeoutException("timeout"), dryRun = true)
    assertEquals("Not checked", n.title.en())
    assertEquals(Tone.CAUTION, n.tone)
    assertEquals(listOf(Fix.RECHECK), n.fixes)
  }

  @Test
  fun aRequestThatNeverLeftSaysNothingWasSent() {
    val n = notice(UnknownHostException("homelab.example"))
    assertEquals(Cause.DISCONNECTED, n.cause)
    assertEquals(listOf(Fix.RECHECK), n.fixes)
    assertEquals(true, n.body!!.en().startsWith("Nothing was sent."))
  }

  @Test
  fun aServerErrorFailedAndIsCheckedAgain() {
    val n = notice(KubeApiException(500, "Internal error occurred: failed calling webhook"))
    assertEquals("Change failed", n.title.en())
    assertEquals(listOf(Fix.RECHECK), n.fixes)
  }

  @Test
  fun aCancelledScreenLockOrAReadOnlyClusterIsAGrayNote() {
    assertEquals(Presentation.NOTE, notice(UnlockException(txt(R.string.unlock_not_confirmed))).presentation)
    assertEquals(Presentation.NOTE, notice(ReadOnlyException()).presentation)
  }

  @Test
  fun lookoutsOwnGuardIsARejectionInItsWords() {
    val n = notice(TxtException(raw("Stopping etcd here would cost its quorum")))
    assertEquals(Cause.REJECTED, n.cause)
    assertEquals("Not sent", n.title.en())
    assertEquals("Stopping etcd here would cost its quorum", n.body?.en())
  }
}
