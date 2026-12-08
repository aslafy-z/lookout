package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.integrations.ArgoDrift
import casa.nerds.lookout.integrations.FluxDrift
import casa.nerds.lookout.navigation.FluxOwner
import casa.nerds.lookout.navigation.HelmReleaseKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.Owner
import casa.nerds.lookout.navigation.OwnerKind
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import org.junit.Assert.assertEquals
import org.junit.Test

class ObjectOwnerTest {

  @Test
  fun theBannerSaysWhatBecomesOfALiveEdit() {
    fun line(argo: String?, drift: ArgoDrift?, flux: FluxOwner? = null, fluxDrift: FluxDrift? = null, owner: Owner? = null) =
      gitOpsLine(
        ObjectDetail(ObjectKey("ConfigMap", "shop", "web"), raw("ConfigMap"), null, gitOpsOwner = argo, gitOpsDrift = drift, fluxOwner = flux, fluxDrift = fluxDrift, owner = owner, links = emptyList(), pod = null, pods = emptyList(), replicas = null, events = emptyList(), yaml = ""),
        "owner",
      ).en()
    assertEquals("Owned by owner. Live edits get reverted.", line("shop", ArgoDrift.REVERTED))
    assertEquals("Owned by owner. Live edits show as drift until the next sync.", line("shop", ArgoDrift.NEXT_SYNC))
    assertEquals("Owned by owner. Live edits show as drift until someone syncs.", line("shop", ArgoDrift.MANUAL))
    // An owner Lookout could not read says only who owns the object.
    assertEquals("Owned by owner.", line("shop", null))
    assertEquals("Owned by owner.", line(null, null, FluxOwner("Kustomization", "flux-system", "apps")))
    // Helm puts nothing back by itself: its banner only names the release.
    assertEquals("Owned by owner.", line(null, null, owner = Owner(OwnerKind.HELM_RELEASE, "db", HelmReleaseKey("shop", "db"))))
  }

  @Test
  fun theFluxBannerFollowsTheSpecOfItsOwner() {
    fun line(fluxDrift: FluxDrift) =
      gitOpsLine(
        ObjectDetail(ObjectKey("ConfigMap", "shop", "web"), raw("ConfigMap"), null, gitOpsOwner = null, fluxOwner = FluxOwner("HelmRelease", "shop", "shop"), fluxDrift = fluxDrift, links = emptyList(), pod = null, pods = emptyList(), replicas = null, events = emptyList(), yaml = ""),
        "owner",
      ).en()
    assertEquals("Owned by owner. Live edits get reverted at the next reconcile, every 10m.", line(FluxDrift.Reverted("10m")))
    assertEquals("Owned by owner. Live edits show as drift until the next upgrade.", line(FluxDrift.Warned))
    assertEquals("Owned by owner. Live edits stay until the next upgrade.", line(FluxDrift.NextUpgrade))
    assertEquals("Owned by owner, suspended. Live edits stay until it resumes.", line(FluxDrift.Suspended))
  }
}
