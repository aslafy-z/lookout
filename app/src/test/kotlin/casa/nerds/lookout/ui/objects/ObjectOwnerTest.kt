package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.ArgoDrift
import casa.nerds.lookout.integrations.ArgoMeta
import casa.nerds.lookout.integrations.FluxDrift
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ObjectOwnerTest {

  @Test
  fun argoIsReadFromItsTrackingAnnotationThenItsInstanceLabel() {
    assertEquals("shop", ObjectViewModel.argoApp(emptyMap(), mapOf("argocd.argoproj.io/tracking-id" to "shop:apps/Deployment:web/shop")))
    assertEquals("shop", ObjectViewModel.argoApp(mapOf("argocd.argoproj.io/instance" to "shop"), emptyMap()))
    assertNull(ObjectViewModel.argoApp(mapOf("app" to "shop"), emptyMap()))
  }

  @Test
  fun fluxIsReadFromTheLabelOfWhatAppliedTheObject() {
    assertEquals(FluxOwner("Kustomization", "apps", "flux-system"), ObjectViewModel.fluxOwner(mapOf("kustomize.toolkit.fluxcd.io/name" to "apps", "kustomize.toolkit.fluxcd.io/namespace" to "flux-system")))
    assertEquals(FluxOwner("HelmRelease", "podinfo", null), ObjectViewModel.fluxOwner(mapOf("helm.toolkit.fluxcd.io/name" to "podinfo")))
    assertNull(ObjectViewModel.fluxOwner(mapOf("kustomize.toolkit.fluxcd.io/name" to "")))
    assertNull(ObjectViewModel.fluxOwner(mapOf("app" to "shop")))
  }

  @Test
  fun theOwningAppIsFoundByItsNameOrItsNamespaceAndName() {
    val apps = listOf(ArgoApp(ArgoMeta("web", "argocd")), ArgoApp(ArgoMeta("shop", "team-a")))
    assertEquals("argocd", ObjectViewModel.owningApp(apps, "web")?.metadata?.namespace)
    // An app outside Argo CD's namespace is tracked as <namespace>_<name>.
    assertEquals("shop", ObjectViewModel.owningApp(apps, "team-a_shop")?.metadata?.name)
    assertNull(ObjectViewModel.owningApp(apps, "api"))
    assertNull(ObjectViewModel.owningApp(null, "web"))
  }

  @Test
  fun theBannerSaysWhatBecomesOfALiveEdit() {
    fun line(argo: String?, drift: ArgoDrift?, flux: FluxOwner? = null, fluxDrift: FluxDrift? = null) =
      gitOpsLine(
        ObjectDetail(ObjectKey("ConfigMap", "shop", "web"), raw("ConfigMap"), null, gitOpsOwner = argo, gitOpsDrift = drift, fluxOwner = flux, fluxDrift = fluxDrift, links = emptyList(), pod = null, pods = emptyList(), replicas = null, events = emptyList(), yaml = ""),
        "owner",
      ).en()
    assertEquals("Owned by owner. Live edits get reverted.", line("shop", ArgoDrift.REVERTED))
    assertEquals("Owned by owner. Live edits show as drift until the next sync.", line("shop", ArgoDrift.NEXT_SYNC))
    assertEquals("Owned by owner. Live edits show as drift until someone syncs.", line("shop", ArgoDrift.MANUAL))
    // An owner Lookout could not read says only who owns the object.
    assertEquals("Owned by owner.", line("shop", null))
    assertEquals("Owned by owner.", line(null, null, FluxOwner("Kustomization", "apps", "flux-system")))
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
