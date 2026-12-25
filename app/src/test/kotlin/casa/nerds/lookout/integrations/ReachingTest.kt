package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the delete of a namespace, or of a kind, says of the objects that take more with them. */
class ReachingTest {
  private val server = FakeServer()
  private val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)

  private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

  private fun app(name: String, resources: String, finalizer: Boolean = true, destination: String = """{"server":"https://kubernetes.default.svc"}""", more: String = "") =
    """{"apiVersion":"argoproj.io/v1alpha1","kind":"Application","metadata":{"name":"$name","namespace":"argocd"$more${if (finalizer) ""","finalizers":["${ArgoDeletes.FINALIZER}"]""" else ""}},
      "spec":{"destination":$destination},"status":{"resources":[$resources]}}"""

  private val elsewhere = """{"kind":"Deployment","name":"web","namespace":"shop"}"""
  private val within = """{"kind":"ConfigMap","name":"web","namespace":"argocd"},{"kind":"Namespace","name":"argocd"}"""

  private fun items(vararg objects: String) = """{"items":[${objects.joinToString()}]}"""

  /** Answers each path that ends with a key of [lists] with its list, and refuses the others. */
  private fun serve(vararg lists: Pair<String, String>) {
    server.dispatcher = { r -> lists.firstOrNull { r.target.endsWith("/" + it.first) }?.let { MockResponse(body = it.second) } ?: MockResponse(code = 403, body = "{}") }
  }

  private fun ofNamespace(vararg served: String, own: List<ApiKind> = emptyList()): ModuleDelete? =
    runBlocking { Reaches.ofNamespace(kube, { _, kind -> "v1".takeIf { kind in served } }, ApiCatalog(own), "argocd") }

  private fun own(kind: String, category: String, namespaced: Boolean = true) =
    ApiKind(ResourceType(kind, "example.org", "v1beta1", kind.lowercase() + "s", namespaced), kind.lowercase(), emptyList(), categories = listOf("crossplane", category))

  private fun managed(name: String, more: String = "") = """{"kind":"Bucket","metadata":{"name":"$name"},"spec":{"forProvider":{},"providerConfigRef":{"name":"default"}$more}}"""

  @Test
  fun whatCrossplaneManagesInTheNamespaceIsFoundByItsCategory() {
    serve(
      "example.org/v1beta1/namespaces/argocd/buckets" to items(managed("a"), managed("b"), managed("kept", ""","managementPolicies":["Observe"]""")),
      "example.org/v1beta1/namespaces/argocd/databases" to items("""{"kind":"Database","metadata":{"name":"shop"},"spec":{"compositionRef":{"name":"small"},"resourceRef":{"kind":"XDatabase","name":"shop-x"}}}"""),
    )
    val told = ofNamespace(own = listOf(own("Bucket", "managed"), own("Database", "claim"), own("App", "composite"), own("Network", "managed", namespaced = false)))
    assertEquals("a claim comes before what is managed", "What these hold outside of the namespace may go with them: Database (1), Bucket (2).", told?.warning?.en())
    assertEquals("a composite is made of what the namespace holds, a cluster-wide kind is not in it", emptyList<String>(), told?.unread)
  }

  @Test
  fun theKindsOfAProviderPastTheMostAreToldAsNotRead() {
    server.dispatcher = { MockResponse(body = items(managed("a"))) }
    val told = ofNamespace(own = (1..Reaches.OWN_KINDS + 8).map { own("Kind$it", "managed") })
    assertEquals("What these hold outside of the namespace may go with them: Kind1 (1), Kind2 (1), Kind3 (1), Kind4 (1), Kind5 (1), Kind6 (1) +34.", told?.warning?.en())
    assertEquals(listOf("Kind41, Kind42, Kind43, Kind44, Kind45, Kind46 +2"), told?.unread)
    assertEquals(Reaches.OWN_KINDS, server.requestCount)
    val claimed = ofNamespace(own = (1..Reaches.OWN_KINDS).map { own("Kind$it", "managed") } + own("Database", "claim"))
    assertEquals("a claim comes before them", listOf("Kind40"), claimed?.unread)
  }

  /** The sheet is not silent when the kinds of the cluster are not known. */
  @Test
  fun withoutTheKindsOfTheClusterThoseKnownAreNotRead() {
    val row = Reaches.notRead.unread.single()
    assertTrue(row, "Application" in row && "VolumeSnapshot" in row)
    assertFalse("it is in no namespace", "NodePool" in row)
  }

  @Test
  fun anAppReachesWhatItDeployedOutsideOfTheNamespace() {
    assertTrue(ArgoDeletes.reaches(json(app("web", "$within,$elsewhere")), "argocd"))
    assertTrue("cluster-wide", ArgoDeletes.reaches(json(app("web", """{"kind":"ClusterRole","name":"web"}""")), "argocd"))
    assertFalse("all of it goes with the namespace", ArgoDeletes.reaches(json(app("web", within)), "argocd"))
    assertTrue("a namespace of that name in another cluster", ArgoDeletes.reaches(json(app("web", within, destination = """{"name":"edge"}""")), "argocd"))
    assertFalse("it leaves what it deployed", ArgoDeletes.reaches(json(app("web", elsewhere, finalizer = false)), "argocd"))
    assertTrue("the delete of the kind", ArgoDeletes.reaches(json(app("web", within)), null))
  }

  @Test
  fun fluxReachesWhatItAppliedOutsideOfTheNamespace() {
    fun kustomization(spec: String, id: String) = json("""{"kind":"Kustomization","spec":{$spec},"status":{"inventory":{"entries":[{"id":"$id","v":"v1"}]}}}""")
    assertTrue(FluxDeletes.reaches(kustomization(""""prune":true""", "shop_web_apps_Deployment"), "argocd"))
    assertFalse(FluxDeletes.reaches(kustomization(""""prune":true""", "argocd_web_apps_Deployment"), "argocd"))
    assertTrue("in another cluster", FluxDeletes.reaches(kustomization(""""prune":true,"kubeConfig":{"secretRef":{"name":"edge"}}""", "argocd_web_apps_Deployment"), "argocd"))
    assertFalse("it does not prune", FluxDeletes.reaches(kustomization(""""prune":false""", "shop_web_apps_Deployment"), "argocd"))
    fun release(target: String) = json("""{"kind":"HelmRelease","spec":{"targetNamespace":"$target"},"status":{"storageNamespace":"argocd"}}""")
    assertTrue(FluxDeletes.reaches(release("shop"), "argocd"))
    assertFalse(FluxDeletes.reaches(release("argocd"), "argocd"))
  }

  @Test
  fun theDeleteOfANamespaceCountsWhatReachesOutside() {
    serve(
      "namespaces/argocd/applications" to items(app("a", elsewhere), app("b", elsewhere), app("c", within)),
      "namespaces/argocd/volumesnapshots" to items("""{"apiVersion":"snapshot.storage.k8s.io/v1","metadata":{"uid":"u-1"}}""", """{"apiVersion":"snapshot.storage.k8s.io/v1","metadata":{"uid":"u-2"}}"""),
      "volumesnapshotcontents" to items("""{"spec":{"deletionPolicy":"Delete","volumeSnapshotRef":{"uid":"u-1"}}}""", """{"spec":{"deletionPolicy":"Retain","volumeSnapshotRef":{"uid":"u-2"}}}"""),
    )
    val told = ofNamespace("Application", "VolumeSnapshot")
    assertEquals("What these hold outside of the namespace may go with them: Application (2), VolumeSnapshot (1).", told?.warning?.en())
    assertEquals(emptyList<String>(), told?.unread)
  }

  @Test
  fun aKindThatIsNotReadIsToldAndOneNotServedIsNot() {
    serve("namespaces/argocd/volumesnapshots" to items("""{"apiVersion":"snapshot.storage.k8s.io/v1","metadata":{"uid":"u-1"}}"""))
    val told = ofNamespace("Application", "VolumeSnapshot")
    assertNull(told?.warning)
    assertEquals("the list of one, the contents of the other", listOf("Application", "VolumeSnapshot"), told?.unread)
    serve("namespaces/argocd/applications" to items())
    assertNull(ofNamespace("Application"))
    assertNull(ofNamespace())
  }

  @Test
  fun aBucketGoesWithItsClaimByItsPolicy() {
    serve(
      "namespaces/argocd/objectbucketclaims" to items(*Array(3) { """{"apiVersion":"objectbucket.io/v1alpha1","spec":{"objectBucketName":"obc-$it"}}""" }),
      "objectbuckets" to items("obc-0".bucket("Delete", "own"), "obc-1".bucket("Retain", "own"), "obc-2".bucket("Delete", "shared"), "obc-9".bucket("Delete", "own")),
      "storageclasses/own" to """{"parameters":{}}""",
      "storageclasses/shared" to """{"parameters":{"bucketName":"there-before"}}""",
    )
    assertEquals("What these hold outside of the namespace may go with them: ObjectBucketClaim (1).", ofNamespace("ObjectBucketClaim")?.warning?.en())
  }

  private fun String.bucket(policy: String, from: String) = """{"metadata":{"name":"$this"},"spec":{"reclaimPolicy":"$policy","storageClassName":"$from"}}"""

  @Test
  fun theDeleteOfAKindIsThatOfEachObject() = runBlocking {
    val apps = listOf(json(app("a", within)), json(app("b", within, finalizer = false)))
    assertEquals("What 1 of them deployed, or the data it stands for, may go with it.", Reaches.ofKind(kube, Argo.GROUP, "Application", apps)?.warning?.en())
    val pools = listOf("3", "0", "2").map { json("""{"kind":"NodePool","status":{"resources":{"nodes":"$it"}}}""") }
    assertEquals("What 2 of them deployed, or the data they stand for, may go with them.", Reaches.ofKind(kube, Karpenter.GROUP, "NodePool", pools)?.warning?.en())
    assertNull(Reaches.ofKind(kube, "example.com", "Widget", listOf(json("""{"kind":"Widget","spec":{}}"""))))
    assertNull(Reaches.ofKind(kube, Argo.GROUP, "Application", emptyList()))
    val cut = Reaches.ofKind(kube, Karpenter.GROUP, "NodePool", pools, first = true)
    assertEquals("What 2 of the first 3 deployed, or the data they stand for, may go with them.", cut?.warning?.en())
    assertEquals("What goes with them is counted on the first 3.", cut?.note?.en())
  }

  @Test
  fun aSetTakesTheAppsItMade() {
    val sets = listOf("s-1", "s-2").map { json("""{"apiVersion":"argoproj.io/v1alpha1","kind":"ApplicationSet","metadata":{"uid":"$it"}}""") }
    fun told() = runBlocking { Reaches.ofKind(kube, Argo.GROUP, "ApplicationSet", sets) }?.warning?.en()
    fun made(by: String, finalizer: Boolean) = app(by, elsewhere, finalizer, more = ""","ownerReferences":[{"kind":"ApplicationSet","uid":"$by"}]""")
    serve("argoproj.io/v1alpha1/applications" to items(made("s-1", true), made("s-2", false)))
    assertEquals("What 1 of them deployed, or the data it stands for, may go with it.", told())
    serve()
    assertEquals("the apps are not read: any of them may", "What 2 of them deployed, or the data they stand for, may go with them.", told())
  }

  @Test
  fun aKindIsToldOnce() {
    val kinds = IntegrationModules.all.flatMap { module -> module.reaching.map { it.group to it.kind } }
    assertEquals(kinds.distinct(), kinds)
  }
}
