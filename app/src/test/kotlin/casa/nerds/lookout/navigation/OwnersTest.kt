package casa.nerds.lookout.navigation

import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.ArgoMeta
import casa.nerds.lookout.integrations.ArgoResource
import casa.nerds.lookout.integrations.ArgoStatus
import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OwnersTest {

  @Test
  fun argoIsReadFromItsTrackingAnnotationThenItsInstanceLabel() {
    assertEquals("shop", Owners.argoApp(emptyMap(), mapOf("argocd.argoproj.io/tracking-id" to "shop:apps/Deployment:web/shop")))
    assertEquals("shop", Owners.argoApp(mapOf("argocd.argoproj.io/instance" to "shop"), emptyMap()))
    assertNull(Owners.argoApp(mapOf("app" to "shop"), emptyMap()))
  }

  @Test
  fun fluxIsReadFromTheLabelsOfWhatAppliedTheObject() {
    assertEquals(FluxOwner("Kustomization", "flux-system", "apps"), Owners.flux(mapOf("kustomize.toolkit.fluxcd.io/name" to "apps", "kustomize.toolkit.fluxcd.io/namespace" to "flux-system")))
    assertEquals(FluxOwner("HelmRelease", null, "podinfo"), Owners.flux(mapOf("helm.toolkit.fluxcd.io/name" to "podinfo")))
    assertNull(Owners.flux(mapOf("kustomize.toolkit.fluxcd.io/name" to "")))
    assertNull(Owners.flux(mapOf("app" to "shop")))
  }

  @Test
  fun theOwningAppIsFoundByItsNameOrItsNamespaceAndName() {
    val apps = listOf(ArgoApp(ArgoMeta("web", "argocd")), ArgoApp(ArgoMeta("shop", "team-a")))
    assertEquals("argocd", Owners.owningApp(apps, "web")?.metadata?.namespace)
    // An app outside Argo CD's namespace is tracked as <namespace>_<name>.
    assertEquals("shop", Owners.owningApp(apps, "team-a_shop")?.metadata?.name)
    assertNull(Owners.owningApp(apps, "api"))
    assertNull(Owners.owningApp(null, "web"))
  }

  @Test
  fun anArgoAppOpensItsPageElseTheListOfApps() {
    val apps = listOf(ArgoApp(ArgoMeta("media", "argocd")))
    assertEquals(Owner(OwnerKind.ARGO_APP, "media", ObjectKey("Application", "argocd", "media", KnownVersions.ARGO)), Owners.of("media", true, apps, null, false, null))
    // An app the list does not hold yet opens the list of apps.
    assertEquals(ArgoAppsKey, Owners.of("media", true, null, null, false, null)?.target)
    // Without the Argo CD screens the owner is named with nothing to open.
    assertEquals(Owner(OwnerKind.ARGO_APP, "media", null), Owners.of("media", false, apps, null, false, null))
  }

  @Test
  fun aFluxObjectOpensItsPageWhenItsLabelsSayItsNamespace() {
    val kustomization = FluxOwner("Kustomization", "flux-system", "apps")
    assertEquals(Owner(OwnerKind.FLUX_KUSTOMIZATION, "apps", ObjectKey("Kustomization", "flux-system", "apps", IntegrationPages.FLUX_KUSTOMIZE)), Owners.of(null, false, null, kustomization, true, null))
    val release = FluxOwner("HelmRelease", "apps", "podinfo")
    assertEquals(ObjectKey("HelmRelease", "apps", "podinfo", IntegrationPages.FLUX_HELM), Owners.of(null, false, null, release, true, HelmReleaseKey("apps", "podinfo"))?.target)
    assertNull(Owners.of(null, false, null, FluxOwner("Kustomization", null, "apps"), true, null)?.target)
    assertNull(Owners.of(null, false, null, kustomization, false, null)?.target)
  }

  @Test
  fun argoComesBeforeFluxAndFluxBeforeHelm() {
    val helm = HelmReleaseKey("db", "postgres")
    assertEquals(OwnerKind.ARGO_APP, Owners.of("media", true, null, FluxOwner("Kustomization", "flux-system", "apps"), true, helm)?.kind)
    assertEquals(OwnerKind.FLUX_HELM_RELEASE, Owners.of(null, true, null, FluxOwner("HelmRelease", "db", "postgres"), true, helm)?.kind)
    assertEquals(Owner(OwnerKind.HELM_RELEASE, "postgres", helm), Owners.of(null, true, null, null, true, helm))
    assertNull(Owners.of(null, true, null, null, true, null))
  }

  @Test
  fun aLogBelongsToItsWorkloadThenToTheOwnerThatHasAPage() {
    val web = WorkloadRef("Deployment", "shop", "web")
    val app = ObjectKey("Application", "argocd", "shop", KnownVersions.ARGO)
    val chain = ownerChain(web, Owner(OwnerKind.ARGO_APP, "shop", app))
    assertEquals(listOf("Deployment web", "Argo CD app shop"), chain.map { it.label.en() })
    assertEquals(listOf(ObjectKey("Deployment", "shop", "web"), app), chain.map { it.target })
    // An owner with no page to open is left out: the chain is made of links.
    assertEquals(listOf("Deployment web"), ownerChain(web, Owner(OwnerKind.ARGO_APP, "shop", null)).map { it.label.en() })
    assertEquals(listOf(ObjectKey("Pod", "shop", "debug")), ownerChain(WorkloadRef("Pod", "shop", "debug"), null).map { it.target })
  }

  @Test
  fun nowFindsTheAppOfAWorkloadInTheResourcesTheAppsList() {
    fun app(name: String, vararg resources: ArgoResource) = ArgoApp(ArgoMeta(name, "argocd"), status = ArgoStatus(resources = resources.toList()))
    val owners =
      Owners.argoWorkloads(
        listOf(
          app("shop", ArgoResource("apps", "Deployment", "shop", "web"), ArgoResource("", "Service", "shop", "web"), ArgoResource("batch", "Job", "shop", "migrate", hook = true)),
          app("other", ArgoResource("apps", "Deployment", "shop", "web"), ArgoResource("apps", "StatefulSet", "db", "postgres")),
        )
      )
    assertEquals(Owner(OwnerKind.ARGO_APP, "shop", ObjectKey("Application", "argocd", "shop", KnownVersions.ARGO)), owners[WorkloadRef("Deployment", "shop", "web")])
    assertEquals("other", owners[WorkloadRef("StatefulSet", "db", "postgres")]?.name)
    // A Service is no workload, and a hook is run by the sync, not kept by the app.
    assertEquals(2, owners.size)
  }
}
