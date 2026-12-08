package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.ArgoDrift
import casa.nerds.lookout.integrations.ArgoMeta
import casa.nerds.lookout.navigation.ObjectKey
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
    assertEquals("Kustomization" to "apps", ObjectViewModel.fluxOwner(mapOf("kustomize.toolkit.fluxcd.io/name" to "apps", "kustomize.toolkit.fluxcd.io/namespace" to "flux-system")))
    assertEquals("HelmRelease" to "podinfo", ObjectViewModel.fluxOwner(mapOf("helm.toolkit.fluxcd.io/name" to "podinfo")))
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
    fun line(argo: String?, drift: ArgoDrift?, flux: Pair<String, String>? = null) =
      gitOpsLine(ObjectDetail(ObjectKey("ConfigMap", "shop", "web"), raw("ConfigMap"), null, gitOpsOwner = argo, gitOpsDrift = drift, fluxOwner = flux, links = emptyList(), pod = null, pods = emptyList(), replicas = null, events = emptyList(), yaml = ""))
    assertEquals(R.string.object_gitops_owner, line("shop", ArgoDrift.REVERTED))
    assertEquals(R.string.object_gitops_owner_next_sync, line("shop", ArgoDrift.NEXT_SYNC))
    assertEquals(R.string.object_gitops_owner_manual, line("shop", ArgoDrift.MANUAL))
    // An app Lookout could not read says only who owns the object.
    assertEquals(R.string.object_gitops_owner_unknown, line("shop", null))
    assertEquals(R.string.object_gitops_owner, line(null, null, "Kustomization" to "apps"))
  }
}
