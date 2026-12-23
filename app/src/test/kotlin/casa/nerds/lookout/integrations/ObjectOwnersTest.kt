package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.navigation.ArgoAppsKey
import casa.nerds.lookout.navigation.HelmReleaseKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.Owner
import casa.nerds.lookout.text.en
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ObjectOwnersTest {

  private val argoMark = mapOf("argocd.argoproj.io/tracking-id" to "shop:apps/Deployment:web/shop")
  private val fluxMark = mapOf("kustomize.toolkit.fluxcd.io/name" to "apps", "kustomize.toolkit.fluxcd.io/namespace" to "flux-system")
  private val helmMark = mapOf("meta.helm.sh/release-name" to "postgres", "meta.helm.sh/release-namespace" to "db")
  private val composed =
    """{"metadata":{"name":"web","labels":{"crossplane.io/composite":"shop"},"ownerReferences":[{"apiVersion":"platform.example.com/v1","kind":"Website","name":"shop","uid":"u1","controller":true}]}}"""

  /** Reads of a cluster that serves no kind of an integration: no request is made. */
  private fun reads(on: Boolean = true) =
    object : OwnerReads {
      override val kube: KubeClient
        get() = error("nothing is read")

      override val versionOf: VersionOf = { _, _ -> null }

      override fun on(kind: IntegrationKind) = on

      override suspend fun typeOf(kind: String, group: String): ResourceType? = null

      override suspend fun pageOf(owner: ObjectFacts.Owner) = ObjectKey(owner.kind, "web", owner.name, owner.group)
    }

  private suspend fun owner(labels: Map<String, String> = emptyMap(), annotations: Map<String, String> = emptyMap(), raw: String = "{}", on: Boolean = true): Owner? =
    IntegrationModules.owner(MarkedObject(KubeClient.json.decodeFromString(JsonObject.serializer(), raw), "Deployment", "shop", "web", labels, annotations), reads(on))

  private fun app(name: String, namespace: String, sync: String = "{}") =
    KubeClient.json.decodeFromString(ArgoApp.serializer(), """{"metadata":{"name":"$name","namespace":"$namespace"},"spec":{"syncPolicy":$sync}}""")

  @Test
  fun argoComesBeforeFluxThenCrossplaneThenHelm() = runTest {
    assertEquals(IntegrationKind.ARGO_CD, owner(fluxMark, argoMark + helmMark, composed)?.by)
    assertEquals(IntegrationKind.FLUX, owner(fluxMark, helmMark, composed)?.by)
    assertEquals(IntegrationKind.CROSSPLANE, owner(annotations = helmMark, raw = composed)?.by)
    assertEquals(IntegrationKind.HELM, owner(annotations = helmMark)?.by)
    assertNull(owner(mapOf("app" to "shop")))
  }

  @Test
  fun argoIsReadFromItsTrackingAnnotationThenItsInstanceLabel() = runTest {
    assertEquals("shop", owner(annotations = argoMark)?.name)
    assertEquals("shop", owner(mapOf("argocd.argoproj.io/instance" to "shop"))?.name)
    assertEquals("Argo CD app shop", owner(annotations = argoMark)?.label?.en())
  }

  @Test
  fun anArgoAppOpensItsPageElseTheListOfApps() = runTest {
    val owner = owner(annotations = argoMark)!!
    assertEquals("not read yet, or not held by the list", ArgoAppsKey, ArgoOwners.settled(owner, null).target)
    assertEquals(ArgoAppsKey, ArgoOwners.settled(owner, listOf(app("media", "argocd"))).target)
    assertEquals(ObjectKey("Application", "argocd", "shop", KnownVersions.ARGO), ArgoOwners.settled(owner, listOf(app("shop", "argocd"))).target)
    val off = owner(annotations = argoMark, on = false)!!
    assertNull("without the Argo CD screens the owner is named with nothing to open", off.target)
    assertEquals("and its apps are not read", off, IntegrationModules.settled(off) { error("read") })
  }

  @Test
  fun theOwningAppIsFoundByItsNameOrItsNamespaceAndName() {
    val apps = listOf(app("web", "argocd"), app("shop", "team-a"))
    assertEquals("argocd", ArgoOwners.owning(apps, "web")?.metadata?.namespace)
    // An app outside Argo CD's namespace is tracked as <namespace>_<name>.
    assertEquals("shop", ArgoOwners.owning(apps, "team-a_shop")?.metadata?.name)
    assertNull(ArgoOwners.owning(apps, "api"))
    assertNull(ArgoOwners.owning(null, "web"))
  }

  @Test
  fun anArgoAppSaysWhatItsSyncPolicyDoesWithAChange() = runTest {
    val owner = owner(annotations = argoMark)!!
    fun with(sync: String) = ArgoOwners.settled(owner, listOf(app("shop", "argocd", sync)))
    val reverted = with("""{"automated":{"selfHeal":true}}""")
    assertEquals("Owned by Argo CD app shop. Live edits get reverted.", reverted.line.en())
    assertEquals("Argo CD app shop will undo this", reverted.edit?.title?.en())
    val next = with("""{"automated":{}}""")
    assertEquals("Owned by Argo CD app shop. Live edits show as drift until the next sync.", next.line.en())
    assertEquals("Argo CD app shop undoes this at its next sync", next.edit?.title?.en())
    val manual = with("{}")
    assertEquals("Owned by Argo CD app shop. Live edits show as drift until someone syncs.", manual.line.en())
    assertEquals("Argo CD app shop will show this as drift", manual.edit?.title?.en())
    assertEquals("It stays until someone syncs, which undoes it. Make the change in Git to keep it.", manual.edit?.body?.en())
    // An app Lookout could not read says only who owns the object.
    assertEquals("Owned by Argo CD app shop.", owner.line.en())
    assertEquals("Argo CD app shop may undo this", owner.edit?.title?.en())
  }

  @Test
  fun fluxIsReadFromTheLabelsOfWhatAppliedTheObject() {
    assertEquals(FluxMark("Kustomization", "flux-system", "apps"), FluxOwners.mark(fluxMark))
    assertEquals(FluxMark("HelmRelease", null, "podinfo"), FluxOwners.mark(mapOf("helm.toolkit.fluxcd.io/name" to "podinfo")))
    assertNull(FluxOwners.mark(mapOf("kustomize.toolkit.fluxcd.io/name" to "")))
    assertNull(FluxOwners.mark(mapOf("app" to "shop")))
  }

  @Test
  fun aFluxObjectOpensItsPageWhenItsLabelsSayItsNamespace() {
    assertEquals(ObjectKey("Kustomization", "flux-system", "apps", IntegrationPages.FLUX_KUSTOMIZE), FluxOwners.owner(FluxMark("Kustomization", "flux-system", "apps"), true, null).target)
    assertEquals(ObjectKey("HelmRelease", "apps", "podinfo", IntegrationPages.FLUX_HELM), FluxOwners.owner(FluxMark("HelmRelease", "apps", "podinfo"), true, null).target)
    assertNull(FluxOwners.owner(FluxMark("Kustomization", null, "apps"), true, null).target)
    assertNull(FluxOwners.owner(FluxMark("Kustomization", "flux-system", "apps"), false, null).target)
  }

  @Test
  fun aFluxObjectSaysWhenItPutsGitBack() {
    fun of(drift: FluxDrift?) = FluxOwners.owner(FluxMark("Kustomization", "flux-system", "apps"), true, drift)
    fun says(line: String, title: String, drift: FluxDrift?) {
      assertEquals(line, of(drift).line.en())
      assertEquals(title, of(drift).edit?.title?.en())
    }
    says("Owned by Flux Kustomization apps. Live edits get reverted at the next reconcile, every 10m.", "Flux Kustomization apps undoes this at its next reconcile", FluxDrift.Reverted("10m"))
    says("Owned by Flux Kustomization apps. Live edits show as drift until the next upgrade.", "Flux Kustomization apps will show this as drift", FluxDrift.Warned)
    says("Owned by Flux Kustomization apps. Live edits stay until the next upgrade.", "Flux Kustomization apps undoes this at its next upgrade", FluxDrift.NextUpgrade)
    says("Owned by Flux Kustomization apps, suspended. Live edits stay until it resumes.", "Flux Kustomization apps is suspended", FluxDrift.Suspended)
    says("Owned by Flux Kustomization apps, which leaves it as it is. Live edits stay.", "Flux Kustomization apps leaves this object as it is", FluxDrift.Left)
    says("Owned by Flux Kustomization apps.", "Flux Kustomization apps may undo this", null)
    assertEquals("It reconciles every 10m. Make the change in Git to keep it.", of(FluxDrift.Reverted("10m")).edit?.body?.en())
    assertEquals("The change stays, and Git no longer says what runs. Make it in Git too.", of(FluxDrift.Left).edit?.body?.en())
  }

  @Test
  fun aCompositeOwnsWhatItMade() = runTest {
    val made = owner(raw = composed)!!
    assertEquals("Website shop", made.label.en())
    assertEquals(ObjectKey("Website", "web", "shop", "platform.example.com"), made.target)
    assertTrue(made.made)
    assertEquals("Owned by Website shop. Live edits get reverted.", made.line.en())
    val left = CrossplaneOwners.owner(ObjectFacts.Owner("Website", "platform.example.com", "shop"), ObjectKey("Website", "web", "shop", "platform.example.com"), false)
    assertEquals("Owned by Website shop, which leaves it as it is. Live edits stay.", left.line.en())
    assertEquals("Website shop leaves this object as it is", left.edit?.title?.en())
  }

  @Test
  fun aHelmReleaseOwnsOnlyWhileHelmStoresIt() = runTest {
    val owner = owner(annotations = helmMark)!!
    assertEquals(HelmReleaseKey("db", "postgres"), owner.target)
    // Helm puts nothing back by itself: its banner only names the release, and a change has no caution.
    assertEquals("Owned by Helm release postgres.", owner.line.en())
    assertNull(owner.edit)
    assertNull("its releases could not be read", HelmModule.settled(owner, null))
    assertNull("not stored", HelmModule.settled(owner, HelmList(emptyList(), secretsDenied = false)))
    assertNull("Helm is off", owner(annotations = helmMark, on = false))
  }

  @Test
  fun anOwnerKeptFromAnEarlierRunIsFoundByItsPage() {
    val app = ObjectKey("Application", "argocd", "shop", KnownVersions.ARGO)
    assertEquals("Argo CD app shop", IntegrationModules.ownerAt(app)?.label?.en())
    assertEquals(app, IntegrationModules.ownerAt(app)?.target)
    assertNull(IntegrationModules.ownerAt(ObjectKey("Application", "shop", "shop", "app.k8s.io")))
  }

  @Test
  fun nowFindsTheAppOfAWorkloadInTheResourcesTheAppsList() {
    fun app(name: String, vararg resources: ArgoResource) = ArgoApp(ArgoMeta(name, "argocd"), status = ArgoStatus(resources = resources.toList()))
    val owners =
      ArgoOwners.workloads(
        listOf(
          app("shop", ArgoResource("apps", "Deployment", "shop", "web"), ArgoResource("", "Service", "shop", "web"), ArgoResource("batch", "Job", "shop", "migrate", hook = true)),
          app("other", ArgoResource("apps", "Deployment", "shop", "web"), ArgoResource("apps", "StatefulSet", "db", "postgres")),
        )
      )
    assertEquals(ObjectKey("Application", "argocd", "shop", KnownVersions.ARGO), owners[WorkloadRef("Deployment", "shop", "web")]?.target)
    assertEquals("other", owners[WorkloadRef("StatefulSet", "db", "postgres")]?.name)
    // A Service is no workload, and a hook is run by the sync, not kept by the app.
    assertEquals(2, owners.size)
  }
}
