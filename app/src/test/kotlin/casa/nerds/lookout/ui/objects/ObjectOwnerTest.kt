package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.data.Presentation
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.integrations.ArgoDrift
import casa.nerds.lookout.kube.WriteAction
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
    assertEquals("Owned by owner, which leaves it as it is. Live edits stay.", line(FluxDrift.Left))
  }

  @Test
  fun theSheetOfAChangeCautionsWithWhatWillUndoIt() {
    fun caution(drift: ArgoDrift?, fluxDrift: FluxDrift? = null) =
      managedCaution(
        ObjectDetail(ObjectKey("Deployment", "home", "zigbee2mqtt", "apps"), raw("Deployment"), null, gitOpsOwner = if (fluxDrift == null) "home-automation" else null, gitOpsDrift = drift, fluxOwner = fluxDrift?.let { FluxOwner("Kustomization", "flux-system", "apps") }, fluxDrift = fluxDrift, links = emptyList(), pod = null, pods = emptyList(), replicas = null, events = emptyList(), yaml = ""),
        "Argo CD app home-automation",
      )
    // Self-heal on: undone within moments. Synced by hand: drift until someone syncs.
    caution(ArgoDrift.REVERTED).let {
      assertEquals("Argo CD app home-automation will undo this", it.title.en())
      assertEquals(Tone.CAUTION, it.tone)
      assertEquals(Presentation.INLINE, it.presentation)
    }
    assertEquals("Argo CD app home-automation will show this as drift", caution(ArgoDrift.MANUAL).title.en())
    assertEquals("It stays until someone syncs, which undoes it. Make the change in Git to keep it.", caution(ArgoDrift.MANUAL).body?.en())
    assertEquals("Argo CD app home-automation may undo this", caution(null).title.en())
    assertEquals("Argo CD app home-automation undoes this at its next sync", caution(ArgoDrift.NEXT_SYNC).title.en())
  }

  @Test
  fun aFluxOwnerSaysWhenItPutsGitBack() {
    fun caution(fluxDrift: FluxDrift?) =
      managedCaution(
        ObjectDetail(ObjectKey("Deployment", "shop", "web", "apps"), raw("Deployment"), null, gitOpsOwner = null, fluxOwner = FluxOwner("Kustomization", "flux-system", "apps"), fluxDrift = fluxDrift, links = emptyList(), pod = null, pods = emptyList(), replicas = null, events = emptyList(), yaml = ""),
        "Kustomization apps",
      )
    assertEquals("Kustomization apps undoes this at its next reconcile", caution(FluxDrift.Reverted("10m")).title.en())
    assertEquals("It reconciles every 10m. Make the change in Git to keep it.", caution(FluxDrift.Reverted("10m")).body?.en())
    assertEquals("Kustomization apps will show this as drift", caution(FluxDrift.Warned).title.en())
    assertEquals("Kustomization apps undoes this at its next upgrade", caution(FluxDrift.NextUpgrade).title.en())
    assertEquals("Kustomization apps is suspended", caution(FluxDrift.Suspended).title.en())
    assertEquals("Kustomization apps leaves this object as it is", caution(FluxDrift.Left).title.en())
    assertEquals("The change stays, and Git no longer says what runs. Make it in Git too.", caution(FluxDrift.Left).body?.en())
    assertEquals("Kustomization apps may undo this", caution(null).title.en())
  }

  @Test
  fun onlyAChangeGitHoldsIsCautioned() {
    assertEquals(true, heldInGit(WriteAction.Scale("Deployment", "shop", "web", 2, 3)))
    assertEquals(false, heldInGit(WriteAction.Restart("Deployment", "shop", "web")))
    assertEquals(false, heldInGit(WriteAction.RunCronJob("shop", "backup", "backup-manual-1")))
  }
}
