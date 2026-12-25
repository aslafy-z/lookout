package casa.nerds.lookout.ui.components

import casa.nerds.lookout.R
import casa.nerds.lookout.data.Cause
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.NotUnlockedException
import casa.nerds.lookout.data.Presentation
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.ReadOnlyException
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.data.writeFailure
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.PartlyDoneException
import casa.nerds.lookout.oidc.OidcSession
import casa.nerds.lookout.oidc.SignInRequired
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OperationNoticeTest {
  private fun notice(e: Throwable, dryRun: Boolean = false, name: String? = null) = operationNotice(e, ReadFailure.of(e), dryRun, name = name)

  @Test
  fun aChangeTheServerTurnsDownIsRejectedInItsWords() {
    val policy = KubeApiException(422, "ValidatingAdmissionPolicy 'max-replicas' denied request: at most 5 replicas")
    val n = notice(policy)
    assertEquals(Cause.REJECTED, n.cause)
    assertEquals(Tone.CRITICAL, n.tone)
    assertEquals("Change rejected", n.title.en())
    // The admission's own sentence, then what became of the change; the server's words whole as the details.
    assertEquals("at most 5 replicas. Nothing was changed.", n.body?.en())
    assertEquals(policy.message, n.detail?.en())
    assertEquals(emptyList<Fix>(), n.fixes)
    assertEquals(Presentation.EXPANDED, n.presentation)
    assertEquals("Change rejected by the dry run", notice(policy, dryRun = true).title.en())
  }

  @Test
  fun aRoleThatMayNotChangeItIsAGrayFactWithItsAccess() {
    val n = notice(KubeApiException(403, "deployments.apps \"shop\" is forbidden: User \"viewer\" cannot patch resource \"deployments\" in API group \"apps\" in the namespace \"shop\""))
    assertEquals(Cause.DENIED, n.cause)
    assertEquals(Tone.NEUTRAL, n.tone)
    assertEquals(listOf(Fix.SEE_ACCESS), n.fixes)
    assertEquals("Access denied", n.title.en())
    assertEquals("These credentials may not patch deployments in shop.", n.body?.en())
  }

  @Test
  fun refusedCredentialsAreMendedOnTheClusterPage() {
    val n = notice(KubeApiException(401, "Unauthorized"))
    assertEquals(Tone.CRITICAL, n.tone)
    assertEquals(listOf(Fix.CLUSTER_SETTINGS), n.fixes)
  }

  @Test
  fun aSignInThatEndedIsMadeAgainFromTheSheet() {
    val ended = SignInRequired(OidcSession.LAPSED)
    val checked = notice(ended, dryRun = true)
    assertEquals("Signed out", checked.title.en())
    // The title and the button say it all.
    assertEquals(null, checked.body)
    assertEquals(listOf(Fix.SIGN_IN), checked.fixes)
    assertTrue(nextIsSignIn(checked))
    assertFalse(nextIsRecheck(checked, null))
    // It never left: the outcome is known.
    assertEquals("Nothing was changed.", notice(ended).body?.en())
    val refused = KubeApiException(401, "Unauthorized")
    assertTrue(nextIsSignIn(operationNotice(refused, ReadFailure.of(refused, signIn = true), dryRun = false)))
    // The credentials of a kubeconfig have no sign-in.
    assertFalse(nextIsSignIn(notice(refused)))
    assertFalse(nextIsSignIn(null))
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
  fun aChangeThatStoppedMidwayNeverSaysNothingWasChanged() {
    val n = notice(PartlyDoneException(raw("data-db-1: exceeded quota. Grown: data-db-0."), KubeApiException(422, "exceeded quota")))
    assertEquals("Partly done", n.title.en())
    assertEquals("data-db-1: exceeded quota. Grown: data-db-0.", n.body?.en())
    assertEquals(Tone.CRITICAL, n.tone)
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

  @Test
  fun aLinkThatBrokeAfterTheRequestLeftIsNotConfirmedNotUnsent() {
    val reset = java.net.SocketException("Connection reset")
    assertEquals("Change not confirmed", notice(reset).title.en())
    assertEquals("Not checked", notice(reset, dryRun = true).title.en())
  }

  @Test
  fun aSendOfflineMayHaveLandedAndAMissingNameNeverLeft() {
    val offline = ReadFailure.of(SocketTimeoutException("timeout"), online = false)
    assertEquals(FailureKind.OFFLINE, offline.kind)
    assertEquals("Change not confirmed", operationNotice(SocketTimeoutException("timeout"), offline, dryRun = false).title.en())
    assertEquals(true, notice(UnknownHostException("homelab.example")).body!!.en().startsWith("Nothing was sent."))
  }

  @Test
  fun theFailureAWriteWrapsIsToldTheSame() {
    val timeout = SocketTimeoutException("timeout")
    val wrapped = writeFailure(timeout, ReadFailure.of(timeout))
    assertEquals("Change not confirmed", operationNotice(wrapped, ReadFailure.of(wrapped), dryRun = false).title.en())
  }

  @Test
  fun aServiceBehindTheProxyRefusingIsNotTheKubeconfigs() {
    for (code in listOf(401, 403)) {
      val n = notice(KubeApiException(code, "oauth2-proxy: unauthorized", proxied = true))
      assertEquals(Cause.DENIED, n.cause)
      assertEquals(Tone.NEUTRAL, n.tone)
      assertEquals(emptyList<Fix>(), n.fixes)
    }
  }

  @Test
  fun everyTurnDownOfTheChangeIsARejectionAndAServerErrorOnACheckIsACheckThatFailed() {
    assertEquals(Cause.REJECTED, notice(KubeApiException(405, "method not allowed")).cause)
    assertEquals(Cause.REJECTED, notice(KubeApiException(413, "too large")).cause)
    notice(KubeApiException(500, "webhook failed"), dryRun = true).let {
      assertEquals("Check failed", it.title.en())
      assertEquals(listOf(Fix.RECHECK), it.fixes)
    }
  }

  @Test
  fun aSheetWithoutACheckSaysToLookBeforeSendingAgain() {
    val n = operationNotice(SocketTimeoutException("timeout"), ReadFailure.of(SocketTimeoutException("timeout")), dryRun = false, recheck = false)
    assertEquals(emptyList<Fix>(), n.fixes)
    assertEquals(true, n.body!!.en().contains("Look at what the cluster holds"))
  }

  @Test
  fun aPrepareThatIsNoDryRunNeitherSaysSoNorOffersACheck() {
    assertEquals("Change rejected", operationNotice(KubeApiException(422, "bad matcher"), ReadFailure.of(KubeApiException(422, "bad matcher")), dryRun = true, recheck = false).title.en())
    val timeout = SocketTimeoutException("timeout")
    operationNotice(timeout, ReadFailure.of(timeout), dryRun = true, recheck = false).let {
      assertEquals("Not checked", it.title.en())
      assertEquals(emptyList<Fix>(), it.fixes)
    }
  }

  @Test
  fun aChangeNotUnlockedIsAGate() {
    assertEquals(Presentation.NOTE, notice(NotUnlockedException()).presentation)
  }

  @Test
  fun theSheetsButtonChecksAgainWhenTheLastWordSaysSo() {
    val unconfirmed = notice(SocketTimeoutException("timeout"))
    val rejected = notice(KubeApiException(422, "invalid"))
    assertEquals(true, nextIsRecheck(unconfirmed, null))
    assertEquals(true, nextIsRecheck(null, notice(SocketTimeoutException("timeout"), dryRun = true)))
    assertEquals(false, nextIsRecheck(rejected, null))
    // The send's word wins over the check's: a rejection after a check that could not answer.
    assertEquals(false, nextIsRecheck(rejected, unconfirmed))
    assertEquals(false, nextIsRecheck(null, null))
  }

  @Test
  fun aWebhookTurnDownSaysItsReasonAndOneWithoutAReasonSaysNothingChanged() {
    val webhook = KubeApiException(400, "admission webhook \"validate.kyverno.svc-fail\" denied the request: CPU and memory limits are required")
    assertEquals("CPU and memory limits are required. Nothing was changed.", notice(webhook).body?.en())
    assertEquals("The API server turned this change down. Nothing was changed.", notice(KubeApiException(400, "the body of the request was in an unknown format")).body?.en())
  }

  @Test
  fun anObjectGoneIsNotARejection() {
    val n = operationNotice(KubeApiException(404, "deployments.apps \"shop\" not found"), ReadFailure.of(KubeApiException(404, "deployments.apps \"shop\" not found")), dryRun = true, name = "shop", resource = "deployments")
    assertEquals("Not found", n.title.en())
    assertEquals("It was deleted since this page read it. Nothing was changed.", n.body?.en())
    // Another object the change needs (a pruned revision of a rollback) is named in the server's words, quoted.
    assertEquals("The API server answered “replicasets.apps \"shop-7d87f6cd77\" not found”. Nothing was changed.", notice(KubeApiException(404, "replicasets.apps \"shop-7d87f6cd77\" not found"), name = "shop").body?.en())
    assertEquals(Tone.NEUTRAL, n.tone)
    assertEquals(emptyList<Fix>(), n.fixes)
  }

  @Test
  fun aRoleThatMayNotSaysWhatItMayNotDo() {
    val n = notice(KubeApiException(403, "deployments.apps \"shop\" is forbidden: User \"system:serviceaccount:helm-demo:helm-viewer\" cannot patch resource \"deployments/scale\" in API group \"apps\" in the namespace \"helm-demo\""))
    assertEquals("These credentials may not patch deployments/scale in helm-demo.", n.body?.en())
  }

  @Test
  fun aForbiddenThatIsNoRoleIsATurnDown() {
    val gatekeeper = notice(KubeApiException(403, "admission webhook \"validation.gatekeeper.sh\" denied the request: [deny-privileged] privileged containers are not allowed"))
    assertEquals(Cause.REJECTED, gatekeeper.cause)
    assertEquals("[deny-privileged] privileged containers are not allowed. Nothing was changed.", gatekeeper.body?.en())
    val quota = notice(KubeApiException(403, "jobs.batch \"backup-1\" is forbidden: exceeded quota: compute, requested: pods=1, used: pods=10, limited: pods=10"))
    assertEquals(Cause.REJECTED, quota.cause)
    assertEquals("exceeded quota: compute, requested: pods=1, used: pods=10, limited: pods=10. Nothing was changed.", quota.body?.en())
  }

  @Test
  fun aRoleAtTheClusterScopeAndAnInvalidFieldAreNamed() {
    assertEquals("These credentials may not patch nodes.", notice(KubeApiException(403, "nodes \"n1\" is forbidden: User \"viewer\" cannot patch resource \"nodes\" in API group \"\" at the cluster scope")).body?.en())
    assertEquals("spec.selector: Invalid value: field is immutable. Nothing was changed.", notice(KubeApiException(422, "Deployment.apps \"shop\" is invalid: spec.selector: Invalid value: field is immutable")).body?.en())
  }

  @Test
  fun aServiceBehindTheProxyTurningItDownIsToldInItsWords() {
    val n = notice(KubeApiException(400, "bad matcher format", proxied = true))
    assertEquals(Cause.REJECTED, n.cause)
    assertEquals("bad matcher format", n.body?.en())
  }

  @Test
  fun anAnonymous403IsRefusedCredentialsNotATurnDown() {
    val n = notice(KubeApiException(403, "services \"alertmanager\" is forbidden: User \"system:anonymous\" cannot create resource \"services/proxy\" in API group \"\" in the namespace \"monitoring\""))
    assertEquals("Credentials refused", n.title.en())
    assertEquals(listOf(Fix.CLUSTER_SETTINGS), n.fixes)
  }

  @Test
  fun aMissingObjectOfAnotherKindWithTheSameNameIsNotThePages() {
    val claim = KubeApiException(404, "persistentvolumeclaims \"data\" not found")
    assertEquals("The API server answered “persistentvolumeclaims \"data\" not found”. Nothing was changed.", operationNotice(claim, ReadFailure.of(claim), dryRun = false, name = "data", resource = "replicationsources").body?.en())
    // A change that names a kind only cannot tell its own object from another of that name: the server's words.
    assertEquals("The API server answered “persistentvolumeclaims \"data\" not found”. Nothing was changed.", operationNotice(claim, ReadFailure.of(claim), dryRun = false, name = "data").body?.en())
    val own = KubeApiException(404, "replicationsources.kopiur.io \"data\" not found")
    assertEquals("It was deleted since this page read it. Nothing was changed.", operationNotice(own, ReadFailure.of(own), dryRun = false, name = "data", resource = "replicationsources").body?.en())
  }

  @Test
  fun aRefusalDoesNotRepeatTheObject() {
    val echoed = "{\\\"data\\\":{\\\"zz\\\":1,\\\"text\\\":\\\"" + "x".repeat(400) + "\\\"}}"
    val number = KubeApiException(422, "ConfigMap \"\" is invalid: patch: Invalid value: \"$echoed\": json: cannot unmarshal number into Go struct field ConfigMap.data of type string")
    assertEquals("data takes text only: put its values in quotes. Nothing was changed.", notice(number).body?.en())
    assertEquals("whole in the details", number.message, notice(number).detail?.en())
    val other = KubeApiException(422, "Deployment.apps \"web\" is invalid: patch: Invalid value: \"$echoed\": unknown thing")
    assertEquals("patch: Invalid value: unknown thing. Nothing was changed.", notice(other).body?.en())
    val short = KubeApiException(422, "Deployment.apps \"web\" is invalid: spec.x: Invalid value: \"a\": must be b, spec.y: Invalid value: \"c\\\"d\": no")
    assertEquals("spec.x: Invalid value: \"a\": must be b, spec.y: Invalid value: \"c\\\"d\": no. Nothing was changed.", notice(short).body?.en())
    assertEquals("an open quote", "Invalid value", withoutLongValues("Invalid value: \"" + "y".repeat(300)))
  }
}
