package casa.nerds.lookout.ui.objects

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
}
