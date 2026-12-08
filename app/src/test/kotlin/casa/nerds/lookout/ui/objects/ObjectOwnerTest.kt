package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.ArgoDrift
import casa.nerds.lookout.navigation.FluxOwner
import casa.nerds.lookout.navigation.HelmReleaseKey
import casa.nerds.lookout.navigation.Owner
import casa.nerds.lookout.navigation.OwnerKind
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.raw
import org.junit.Assert.assertEquals
import org.junit.Test

class ObjectOwnerTest {

  @Test
  fun theBannerSaysWhatBecomesOfALiveEdit() {
    fun line(argo: String?, drift: ArgoDrift?, flux: FluxOwner? = null, owner: Owner? = null) =
      gitOpsLine(ObjectDetail(ObjectKey("ConfigMap", "shop", "web"), raw("ConfigMap"), null, gitOpsOwner = argo, gitOpsDrift = drift, fluxOwner = flux, owner = owner, links = emptyList(), pod = null, pods = emptyList(), replicas = null, events = emptyList(), yaml = ""))
    assertEquals(R.string.object_gitops_owner, line("shop", ArgoDrift.REVERTED))
    assertEquals(R.string.object_gitops_owner_next_sync, line("shop", ArgoDrift.NEXT_SYNC))
    assertEquals(R.string.object_gitops_owner_manual, line("shop", ArgoDrift.MANUAL))
    // An app Lookout could not read says only who owns the object.
    assertEquals(R.string.object_gitops_owner_unknown, line("shop", null))
    assertEquals(R.string.object_gitops_owner, line(null, null, FluxOwner("Kustomization", "flux-system", "apps")))
    // Helm puts nothing back by itself: its banner only names the release.
    assertEquals(R.string.object_gitops_owner_unknown, line(null, null, owner = Owner(OwnerKind.HELM_RELEASE, "db", HelmReleaseKey("shop", "db"))))
  }
}
