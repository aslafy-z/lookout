package casa.nerds.lookout.ui.settings

import casa.nerds.lookout.cloud.CloudProvider
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.kube.CertificateEnd
import casa.nerds.lookout.oidc.OidcStatus
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.ui.settings.ClusterPart.ACCESS
import casa.nerds.lookout.ui.settings.ClusterPart.ACT_AS
import casa.nerds.lookout.ui.settings.ClusterPart.INTEGRATIONS
import casa.nerds.lookout.ui.settings.ClusterPart.MACHINES
import casa.nerds.lookout.ui.settings.ClusterPart.NODE_SHELLS
import casa.nerds.lookout.ui.settings.ClusterPart.NOT_IN_USE
import casa.nerds.lookout.ui.settings.ClusterPart.OIDC_FACTS
import casa.nerds.lookout.ui.settings.ClusterPart.SAFETY
import casa.nerds.lookout.ui.settings.ClusterPart.SIGN_IN_CARD
import casa.nerds.lookout.ui.settings.ClusterPart.SIGN_IN_ROW
import casa.nerds.lookout.ui.settings.ClusterPart.TALOS
import casa.nerds.lookout.ui.settings.ClusterPart.VERSIONS
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClusterPartsTest {
  private val now = 1_000L
  private val signedIn = OidcStatus.SignedIn("arn:aws:iam::1:user/ada", now + 900, renews = true)

  private fun cluster(cloud: CloudProvider? = null, problem: String? = null, program: String? = null, oidc: String? = null) =
    StoredCluster("f", "ctx", "https://k", problem?.let(::raw), execProgram = program, oidcIssuer = oidc, cloud = cloud)

  @Test
  fun aNewKubeconfigIsAskedForWhenOnlyItOpensTheCluster() {
    val day = 24 * 3600L
    val fine = CertificateEnd(now + 100 * day, Duration.ofDays(14))
    for (kind in listOf(FailureKind.CREDENTIALS, FailureKind.CERTIFICATE_ENDED, FailureKind.CLIENT_REFUSED, FailureKind.UNTRUSTED, FailureKind.WRONG_NAME))
      assertEquals("$kind", NewConfig.NOW, ClusterParts.newConfig(broken = false, kind, fine, now))
    assertEquals(NewConfig.NOW, ClusterParts.newConfig(broken = true, null, null, now))
    assertEquals(NewConfig.NOW, ClusterParts.newConfig(broken = false, null, CertificateEnd(now - day, Duration.ofDays(14)), now))
    assertEquals(NewConfig.SOON, ClusterParts.newConfig(broken = false, null, CertificateEnd(now + 3 * day, Duration.ofDays(14)), now))
    // The way to the server, a sign-in or a role: another file changes nothing.
    for (kind in listOf(null, FailureKind.NO_ANSWER, FailureKind.OFFLINE, FailureKind.SIGN_IN, FailureKind.FORBIDDEN, FailureKind.SERVER, FailureKind.SERVER_EXPIRED))
      assertEquals("$kind", NewConfig.NO, ClusterParts.newConfig(broken = false, kind, fine, now))
  }

  @Test
  fun aRecognizedPluginAsksForItsSignInWithoutAProblem() {
    assertEquals(ContextStatus.CloudSignIn(CloudProvider.EKS), ContextStatus.of(cluster(CloudProvider.EKS), OidcStatus.SignedOut, now))
    assertEquals(ContextStatus.CloudSignIn(CloudProvider.GKE), ContextStatus.of(cluster(CloudProvider.GKE), OidcStatus.Lapsed("ada"), now))
    assertEquals(ContextStatus.Ready, ContextStatus.of(cluster(CloudProvider.AKS), signedIn, now))
    // Not read yet: nothing to say before the state is known.
    assertEquals(ContextStatus.Ready, ContextStatus.of(cluster(CloudProvider.AKS), null, now))
    assertEquals(ContextStatus.OidcSignIn, ContextStatus.of(cluster(oidc = "https://id"), OidcStatus.SignedOut, now))
  }

  @Test
  fun anUnknownPluginKeepsItsSentenceForDetails() {
    assertEquals(ContextStatus.UnknownPlugin("teleport", raw("User \"u\" signs in with the exec plugin...")), ContextStatus.of(cluster(problem = "User \"u\" signs in with the exec plugin...", program = "teleport"), null, now))
    assertEquals(ContextStatus.Broken(raw("no CA"), null), ContextStatus.of(cluster(problem = "no CA"), null, now))
  }

  @Test
  fun aSignedOutCloudClusterShowsItsCardAndNothingThatReadsIt() {
    assertEquals(listOf(SIGN_IN_CARD, ACT_AS, SAFETY), ClusterParts.of(CloudProvider.EKS, false, OidcStatus.SignedOut, inUse = true, now, talos = true))
    assertEquals(listOf(SIGN_IN_CARD, ACT_AS, SAFETY), ClusterParts.of(CloudProvider.EKS, false, OidcStatus.Lapsed("ada"), inUse = true, now, talos = true))
    assertEquals(listOf(SIGN_IN_CARD, ACT_AS, NOT_IN_USE, SAFETY), ClusterParts.of(CloudProvider.RANCHER, false, OidcStatus.SignedOut, inUse = false, now, talos = true))
  }

  @Test
  fun aCloudClusterWhoseStateIsNotReadShowsNeitherCardNorReads() {
    assertEquals(listOf(ACT_AS, SAFETY), ClusterParts.of(CloudProvider.EKS, false, null, inUse = true, now, talos = true))
  }

  @Test
  fun onlyATalosClusterHasATalosRow() {
    assertEquals(listOf(SIGN_IN_ROW, ACCESS, ACT_AS, VERSIONS, INTEGRATIONS, MACHINES, SAFETY, NODE_SHELLS), ClusterParts.of(CloudProvider.EKS, false, signedIn, inUse = true, now, talos = false))
    assertEquals(listOf(ACCESS, ACT_AS, VERSIONS, INTEGRATIONS, MACHINES, SAFETY, NODE_SHELLS), ClusterParts.of(null, false, null, inUse = true, now, talos = false))
    // Told by the nodes or a pairing, whatever the cloud: a paired cluster keeps it when its nodes do not answer.
    assertTrue(TALOS in ClusterParts.of(CloudProvider.RANCHER, false, signedIn, inUse = true, now, talos = true))
    assertTrue(TALOS in ClusterParts.of(CloudProvider.EKS, false, signedIn, inUse = true, now, talos = true))
    // Only the cluster in use is read: another one has no Talos section.
    assertFalse(TALOS in ClusterParts.of(null, false, null, inUse = false, now, talos = true))
  }

  @Test
  fun otherClustersKeepTheirPage() {
    assertEquals(listOf(ACCESS, ACT_AS, TALOS, VERSIONS, INTEGRATIONS, MACHINES, SAFETY, NODE_SHELLS), ClusterParts.of(null, false, null, inUse = true, now, talos = true))
    assertEquals(listOf(OIDC_FACTS, ACT_AS, SAFETY), ClusterParts.of(null, true, OidcStatus.SignedOut, inUse = true, now, talos = true))
    assertEquals(listOf(OIDC_FACTS, ACCESS, ACT_AS, TALOS, VERSIONS, INTEGRATIONS, MACHINES, SAFETY, NODE_SHELLS), ClusterParts.of(null, true, OidcStatus.SignedIn("ada", now + 60, renews = true), inUse = true, now, talos = true))
    assertFalse(ClusterParts.signedOut(null, null, now))
  }

  @Test
  fun theDemoHasNoTalosToPairNorActAs() {
    assertEquals(listOf(ACCESS, VERSIONS, INTEGRATIONS, MACHINES, SAFETY, NODE_SHELLS), ClusterParts.of(null, false, null, inUse = true, now, talos = true, demo = true))
  }
}
