package casa.nerds.lookout.integrations

import casa.nerds.lookout.data.Presentation
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.en
import java.time.Instant
import java.util.Base64
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HelmTest {

  /** Revision 3 of the release `shop` of `dev/fixtures/helm.sh`, as helm 4.3 stored it in the kind cluster. */
  private val secret: JsonObject = KubeClient.json.parseToJsonElement(javaClass.getResource("/helm/release-secret.json")!!.readText()).jsonObject

  private val now: Instant = Instant.parse("2026-12-07T12:00:00Z")

  private fun stored(name: String, version: String, status: String, modifiedAt: Instant? = null, namespace: String = "apps", created: String? = null) =
    HelmStored(
      HelmStoredMeta(
        "sh.helm.release.v1.$name.v$version",
        namespace,
        mapOf("owner" to "helm", "name" to name, "version" to version, "status" to status) + (modifiedAt?.let { mapOf("modifiedAt" to it.epochSecond.toString()) } ?: emptyMap()),
        created,
      )
    )

  private fun releases(vararg items: HelmStored) = Helm.fold(Helm.revisions(items.toList(), HelmStorage.SECRET))

  @Test
  fun decodesTheReleaseASecretStores() {
    val p = Helm.decode(secret, HelmStorage.SECRET)
    assertEquals("shop", p.name)
    assertEquals("helm-demo", p.namespace)
    assertEquals(3, p.revision)
    assertEquals("deployed", p.status)
    assertEquals("Upgrade complete", p.description)
    assertEquals("demo", p.chart)
    assertEquals("1.0.0", p.chartVersion)
    assertEquals("3.10", p.appVersion)
    assertEquals(Instant.parse("2026-12-07T02:51:32.778725553Z"), p.firstDeployed)
    assertTrue(p.notes!!.startsWith("shop says bonjour from helm-demo."))
    assertFalse(p.notes.endsWith("\n"))
  }

  @Test
  fun valuesAreTheOnesGivenAsYaml() {
    val values = Helm.decode(secret, HelmStorage.SECRET).values
    assertEquals("flux:\n  name: shop\n  namespace: helm-demo\ngreeting: bonjour\npassword: s3cr3t-fixture\nreplicas: 2\n", values)
  }

  private fun given(version: String, values: String) =
    Helm.decode(secret, HelmStorage.SECRET).copy(chartVersion = version, given = KubeClient.json.parseToJsonElement(values).jsonObject)

  @Test
  fun aRevisionNamesTheChartAndTheValuesItChangedAndNoValue() {
    val before = given("1.0.0", """{"replicas":2,"image":{"tag":"1.4","pullPolicy":"Always"},"password":"old-secret","args":["a"],"debug":true}""")
    val now = given("1.1.0", """{"replicas":2,"image":{"tag":"1.5","pullPolicy":"Always"},"password":"new-secret","args":["a","b"],"ingress":{"host":"shop.example.com"},"nodeSelector":{"kubernetes.io/os":"linux"}}""")
    assertEquals(listOf("chart 1.0.0 → 1.1.0", "image.tag", "password", "args", "debug", "ingress", "nodeSelector"), Helm.changed(before, now))
    assertEquals("a key with a dot, as --set takes it", listOf("nodeSelector.kubernetes\\.io/os"), Helm.changed(now, given("1.1.0", now.given.toString().replace("linux", "windows"))))
    assertEquals("a value of the chart taken away with null", listOf("debug"), Helm.changed(given("1.0.0", "{}"), given("1.0.0", """{"debug":null}""")))
    assertEquals(emptyList<String>(), Helm.changed(now, now))
  }

  @Test
  fun theKeysOfAMapOfCredentialsAreNotNamed() {
    fun values(level: Int) = """{"auth":{"users":{"alice":$level},"tokens":{"8f3a1c":$level}},"extraSecrets":{"db":{"dsn":$level}},"apiKeys":{"8f3a1c":$level}}"""
    assertEquals(listOf("auth.users", "auth.tokens", "extraSecrets", "apiKeys"), Helm.changed(given("1.0.0", values(1)), given("1.0.0", values(2))))
  }

  @Test
  fun aChangeToAnotherChartNamesBoth() {
    val before = given("1.0.0", "{}")
    assertEquals(listOf("chart demo 1.0.0 → shop 0.1.0"), Helm.changed(before, before.copy(chart = "shop", chartVersion = "0.1.0")))
  }

  @Test
  fun theValuesAreReadAsGiven() {
    assertEquals(setOf("flux", "greeting", "password", "replicas"), Helm.decode(secret, HelmStorage.SECRET).given.keys)
  }

  @Test
  fun namesTheObjectsOfTheManifestInItsOrder() {
    val objects = Helm.decode(secret, HelmStorage.SECRET).objects
    assertEquals(
      listOf(
        HelmObject("v1", "Secret", null, "shop"),
        HelmObject("v1", "ConfigMap", null, "shop"),
        HelmObject("rbac.authorization.k8s.io/v1", "ClusterRole", null, "helm-demo-shop"),
        HelmObject("v1", "Service", null, "shop"),
        HelmObject("apps/v1", "Deployment", null, "shop"),
      ),
      objects,
    )
    assertEquals(listOf("", "", "rbac.authorization.k8s.io", "", "apps"), objects.map { it.group })
  }

  @Test
  fun keepsTheManifestForTheYamlTab() {
    val manifest = Helm.decode(secret, HelmStorage.SECRET).manifest
    assertEquals(Helm.decode(secret, HelmStorage.SECRET).objects.map { it.name }, Helm.objects(manifest).map { it.first.name })
    assertFalse("no line end at either end", manifest.startsWith("\n") || manifest.endsWith("\n"))
  }

  @Test
  fun findsTheFluxHelmReleaseItsObjectsAreLabelledWith() {
    assertEquals("helm-demo" to "shop", Helm.decode(secret, HelmStorage.SECRET).flux)
  }

  @Test
  fun aConfigMapStoresTheSameReleaseEncodedOnce() {
    val once = Base64.getDecoder().decode(secret["data"]!!.jsonObject["release"]!!.let { (it as JsonPrimitive).content }).decodeToString()
    val configMap =
      JsonObject(
        mapOf(
          "kind" to JsonPrimitive("ConfigMap"),
          "metadata" to JsonObject(mapOf("name" to JsonPrimitive("sh.helm.release.v1.shop.v3"), "namespace" to JsonPrimitive("helm-demo"), "labels" to JsonObject(mapOf("owner" to JsonPrimitive("helm"))))),
          "data" to JsonObject(mapOf("release" to JsonPrimitive(once))),
        )
      )
    assertEquals(Helm.decode(secret, HelmStorage.SECRET), Helm.decode(configMap, HelmStorage.CONFIG_MAP))
  }

  @Test
  fun refusesASecretThatIsNotARelease() {
    val opaque = JsonObject(secret + ("type" to JsonPrimitive("Opaque")))
    assertEquals("sh.helm.release.v1.shop.v3 is not a release stored by Helm.", assertThrows(TxtException::class.java) { Helm.decode(opaque, HelmStorage.SECRET) }.txt.en())
    val renamed = JsonObject(secret + ("metadata" to JsonObject(mapOf("name" to JsonPrimitive("db-password")))))
    assertThrows(TxtException::class.java) { Helm.decode(renamed, HelmStorage.SECRET) }
    // A ConfigMap is taken for a release by its label only.
    assertThrows(TxtException::class.java) { Helm.decode(secret, HelmStorage.CONFIG_MAP) }
  }

  @Test
  fun refusesAPayloadThatDoesNotRead() {
    val broken = JsonObject(secret + ("data" to JsonObject(mapOf("release" to JsonPrimitive("bm90IGEgcmVsZWFzZQ==")))))
    assertEquals("The release stored in sh.helm.release.v1.shop.v3 cannot be read.", assertThrows(TxtException::class.java) { Helm.decode(broken, HelmStorage.SECRET) }.txt.en())
  }

  @Test
  fun readsRevisionsFromLabels() {
    val revisions = Helm.revisions(listOf(HelmStored(secret["metadata"]!!.let { KubeClient.json.decodeFromJsonElement(HelmStoredMeta.serializer(), it) })), HelmStorage.SECRET)
    assertEquals(listOf(HelmRevision("helm-demo", "shop", 3, "deployed", Instant.ofEpochSecond(1796611892), HelmStorage.SECRET)), revisions)
    assertEquals("sh.helm.release.v1.shop.v3", revisions.single().storedAs)
  }

  @Test
  fun datesARevisionByItsCreationWithoutTheLabel() {
    val revision = Helm.revisions(listOf(stored("old", "1", "deployed", created = "2026-12-01T08:00:00Z")), HelmStorage.SECRET).single()
    assertEquals(Instant.parse("2026-12-01T08:00:00Z"), revision.modifiedAt)
  }

  @Test
  fun leavesOutObjectsWithoutTheLabelsOfARevision() {
    val unlabelled = HelmStored(HelmStoredMeta("sh.helm.release.v1.x.v1", "apps", mapOf("owner" to "helm")))
    val noVersion = HelmStored(HelmStoredMeta("x", "apps", mapOf("owner" to "helm", "name" to "x", "version" to "latest")))
    assertEquals(emptyList<HelmRevision>(), Helm.revisions(listOf(unlabelled, noVersion), HelmStorage.SECRET))
  }

  @Test
  fun keepsTheLatestRevisionOfEachRelease() {
    val list =
      releases(
        stored("shop", "2", "superseded"),
        stored("shop", "10", "deployed"),
        stored("shop", "9", "superseded"),
        stored("cache", "1", "deployed"),
        stored("shop", "4", "failed", namespace = "other"),
      )
    assertEquals(listOf("apps/cache", "apps/shop", "other/shop"), list.map { "${it.namespace}/${it.name}" })
    val shop = list[1]
    assertEquals(10, shop.latest.revision)
    assertEquals("deployed", shop.latest.status)
    assertEquals(listOf(10, 9, 2), shop.history.map { it.revision })
  }

  @Test
  fun aFailedUpgradeIsTheLatestRevisionOverTheDeployedOne() {
    val release = releases(stored("shop", "3", "deployed"), stored("shop", "4", "failed")).single()
    assertEquals("failed", release.latest.status)
    assertTrue(Helm.troubled(release, now))
  }

  @Test
  fun aPendingReleaseIsStuckPastTenMinutes() {
    val fresh = releases(stored("a", "1", "pending-install", now.minusSeconds(9 * 60))).single()
    val stuck = releases(stored("b", "2", "pending-upgrade", now.minusSeconds(11 * 60))).single()
    val rollback = releases(stored("c", "5", "pending-rollback", now.minusSeconds(3600))).single()
    val undated = releases(stored("d", "1", "pending-install")).single()
    val going = releases(stored("e", "2", "uninstalling", now.minusSeconds(9 * 60))).single()
    val left = releases(stored("f", "2", "uninstalling", now.minusSeconds(3600))).single()
    val deployed = releases(stored("e", "1", "deployed", now.minusSeconds(3600))).single()
    assertNull(Helm.stuckSince(fresh, now))
    assertEquals(now.minusSeconds(11 * 60), Helm.stuckSince(stuck, now))
    assertEquals(now.minusSeconds(3600), Helm.stuckSince(rollback, now))
    assertNull(Helm.stuckSince(undated, now))
    assertNull(Helm.stuckSince(going, now))
    assertEquals(now.minusSeconds(3600), Helm.stuckSince(left, now))
    assertNull(Helm.stuckSince(deployed, now))
  }

  @Test
  fun listsWhatNeedsALookFirst() {
    val list =
      releases(
        stored("a-fine", "1", "deployed", now),
        stored("b-going", "1", "uninstalling", now),
        stored("c-stuck", "1", "pending-install", now.minusSeconds(3600)),
        stored("d-failed", "1", "failed", now),
        stored("e-busy", "1", "pending-upgrade", now),
      )
    assertEquals(listOf("d-failed", "c-stuck", "b-going", "e-busy", "a-fine"), Helm.byTrouble(list, now).map { it.name })
  }

  @Test
  fun filtersByNameNamespaceAndStatus() {
    val list = releases(stored("shop", "1", "deployed"), stored("cache", "1", "failed"), stored("shop", "1", "deployed", namespace = "staging"))
    assertEquals(listOf("apps/shop", "staging/shop"), Helm.matching(list, "Shop").map { "${it.namespace}/${it.name}" })
    assertEquals(listOf("staging/shop"), Helm.matching(list, "shop stag").map { "${it.namespace}/${it.name}" })
    assertEquals(listOf("cache"), Helm.matching(list, "failed").map { it.name })
    assertEquals(3, Helm.matching(list, "  ").size)
  }

  @Test
  fun searchListsReleasesUnderTheirOwnKind() {
    val indexed = Helm.indexed(releases(stored("shop", "3", "deployed"), stored("broken", "1", "failed"), stored("going", "2", "uninstalling")))
    assertEquals(setOf("Release" to "helm.sh"), indexed.map { it.kind to it.group }.toSet())
    assertEquals(listOf("failed", "uninstalling", null), indexed.map { it.problem })
  }

  @Test
  fun readsObjectsInBlockAndFlowStyle() {
    val manifest =
      """
      ---
      # Source: chart/templates/a.yaml
      apiVersion: v1
      kind: ServiceAccount
      metadata:
        labels:
          app: "x"
          name: not-the-object
        name: 'runner'   # quoted
        namespace: ci
      automountServiceAccountToken: false
      ---
      apiVersion: batch/v1
      kind: CronJob
      metadata: {name: nightly, namespace: ci, labels: {helm.toolkit.fluxcd.io/name: ci, tier: batch}}
      spec:
        jobTemplate:
          metadata:
            name: inner
      ---
      # only a comment

      ---
      kind: List
      items: []
      """
        .trimIndent()
    val objects = Helm.objects(manifest)
    assertEquals(listOf(HelmObject("v1", "ServiceAccount", "ci", "runner"), HelmObject("batch/v1", "CronJob", "ci", "nightly")), objects.map { it.first })
    assertEquals(mapOf("app" to "x", "name" to "not-the-object"), objects[0].second)
    assertEquals(mapOf("helm.toolkit.fluxcd.io/name" to "ci", "tier" to "batch"), objects[1].second)
  }

  @Test
  fun findsTheReleaseOfAFluxHelmRelease() {
    fun helmRelease(json: String) = KubeClient.json.parseToJsonElement(json).jsonObject
    val told = helmRelease("""{"metadata":{"name":"shop","namespace":"flux-system"},"spec":{"targetNamespace":"apps"},"status":{"storageNamespace":"flux-system","history":[{"name":"apps-shop","namespace":"apps","version":3}]}}""")
    assertEquals("flux-system" to "apps-shop", Helm.releaseOf(told))
    val plain = helmRelease("""{"metadata":{"name":"shop","namespace":"apps"},"spec":{},"status":{"history":[{"name":"shop","namespace":"apps"}]}}""")
    assertEquals("apps" to "shop", Helm.releaseOf(plain))
    val older = helmRelease("""{"metadata":{"name":"shop","namespace":"flux-system"},"spec":{"releaseName":"store","targetNamespace":"apps"},"status":{"lastReleaseRevision":4}}""")
    assertEquals("apps" to "store", Helm.releaseOf(older))
    val nothingYet = helmRelease("""{"metadata":{"name":"shop","namespace":"apps"},"spec":{},"status":{}}""")
    assertNull(Helm.releaseOf(nothingYet))
  }

  @Test
  fun findsTheReleaseThatManagesAnObject() {
    assertEquals("apps" to "shop", Helm.managing(mapOf("meta.helm.sh/release-name" to "shop", "meta.helm.sh/release-namespace" to "apps")))
    assertNull(Helm.managing(mapOf("meta.helm.sh/release-name" to "shop")))
    assertNull(Helm.managing(emptyMap()))
  }

  @Test
  fun anObjectLinksOnlyAReleaseHelmStillStores() {
    val list = HelmList(releases(stored("shop", "2", "deployed")), secretsDenied = false)
    assertTrue(Helm.stores(list, "apps", "shop"))
    // Adopted by Argo CD: the annotations name a release whose Secrets are gone.
    assertFalse(Helm.stores(list, "apps", "web"))
    assertFalse(Helm.stores(list, "other", "shop"))
    assertFalse(Helm.stores(null, "apps", "shop"))
  }

  @Test
  fun aReleaseThatFailedSaysTheCommandThatTakesItBack() {
    val release = releases(stored("shop", "4", "superseded"), stored("shop", "5", "deployed"), stored("shop", "6", "failed"), stored("shop", "7", "failed")).single()
    assertEquals(5, Helm.lastDeployed(release)?.revision)
    assertEquals(listOf(null, null, "helm rollback shop 5 -n apps", "helm rollback shop 4 -n apps"), release.history.map { Helm.rollback(release, it) })
  }

  @Test
  fun aReleaseThatNeverWasDeployedHasNoWayBack() {
    val release = releases(stored("shop", "1", "failed"), stored("shop", "2", "pending-upgrade")).single()
    assertNull(Helm.lastDeployed(release))
    assertEquals(listOf(null, null), release.history.map { Helm.rollback(release, it) })
  }

  @Test
  fun aReleaseLeftHalfWaySaysThatHelmRefusesEveryUpgrade() {
    val long = now.minusSeconds(3600)
    fun way(vararg revisions: HelmStored) = Helm.wayOut(releases(*revisions).single(), now)?.let { it.said.en() to it.command }
    val refuses = "refuses every upgrade until this is undone."
    assertEquals("Helm stopped half way and $refuses To go back to revision 1, the last one deployed, on a computer:" to "helm rollback shop 1 -n apps", way(stored("shop", "1", "deployed"), stored("shop", "2", "pending-upgrade", long)))
    assertEquals("Helm stopped in the middle of the first install and $refuses To delete what it made, then install again, on a computer:" to "helm uninstall shop -n apps", way(stored("shop", "1", "pending-install", long)))
    assertEquals(
      "Helm stopped in the middle of the uninstall: some of its objects may still be there, and its name takes no new install. To try again, on a computer:" to "helm uninstall shop -n apps",
      way(stored("shop", "1", "superseded"), stored("shop", "2", "uninstalling", long)),
    )
    assertEquals("Helm stopped half way and $refuses It keeps no revision that was deployed, to go back to." to null, way(stored("shop", "1", "failed"), stored("shop", "2", "pending-upgrade", long)))
    // An upgrade goes over a revision that failed.
    assertEquals("Revision 1 was the last one deployed. To go back to it, on a computer:" to "helm rollback shop 1 -n apps", way(stored("shop", "1", "deployed"), stored("shop", "2", "failed", long)))
    assertNull(way(stored("shop", "1", "failed", long)))
    assertNull("it still runs", way(stored("shop", "1", "deployed"), stored("shop", "2", "pending-upgrade", now.minusSeconds(60))))
    assertNull(way(stored("shop", "1", "deployed", long)))
  }

  @Test
  fun aReleaseKeptInConfigMapsNamesThatDriver() {
    val release = release(revision(2, storage = HelmStorage.CONFIG_MAP), revision(1, storage = HelmStorage.CONFIG_MAP))
    assertEquals("HELM_DRIVER=configmap helm rollback shop 1 -n apps", Helm.lastDeployed(release)?.let { Helm.rollback(release, it) })
  }

  /** What a cluster serves after an upgrade that dropped the beta of its disruption budgets, and pod security policies with the group of the first ingresses. */
  private val upgraded =
    ApiCatalog(
      listOf(
        ApiKind(ResourceType("Deployment", "apps", "v1", "deployments", true), "deployment", emptyList()),
        ApiKind(ResourceType("PodDisruptionBudget", "policy", "v1", "poddisruptionbudgets", true), "poddisruptionbudget", emptyList()),
        ApiKind(ResourceType("Ingress", "networking.k8s.io", "v1", "ingresses", true), "ingress", emptyList()),
        ApiKind(ResourceType("HorizontalPodAutoscaler", "autoscaling", "v2", "horizontalpodautoscalers", true), "horizontalpodautoscaler", emptyList(), listOf("v2", "v1")),
        ApiKind(ResourceType("Widget", "example.com", "v1", "widgets", true), "widget", emptyList()),
      )
    )

  private val deployed = releases(stored("shop", "1", "superseded"), stored("shop", "2", "deployed")).single()

  @Test
  fun aReleaseNamesTheApisOfItsManifestTheClusterNoLongerServes() {
    val budget = HelmObject("policy/v1beta1", "PodDisruptionBudget", null, "shop")
    val ingress = HelmObject("extensions/v1beta1", "Ingress", null, "shop")
    val policy = HelmObject("policy/v1beta1", "PodSecurityPolicy", null, "shop")
    val widget = HelmObject("example.com/v1alpha1", "Widget", null, "shop")
    val objects = listOf(HelmObject("apps/v1", "Deployment", null, "shop"), budget, budget.copy(name = "cart"), ingress, policy, widget)
    assertEquals(listOf(budget, ingress, policy, widget), Helm.removed(deployed, objects, upgraded))
  }

  @Test
  fun anApiStillServedOrUnknownIsNotCalledRemoved() {
    // An older version of the group is served as well, and a kind the catalog does not hold may be one it could not read.
    val objects = listOf(HelmObject("autoscaling/v1", "HorizontalPodAutoscaler", null, "shop"), HelmObject("example.com/v1", "Gadget", null, "shop"))
    assertEquals(emptyList<HelmObject>(), Helm.removed(deployed, objects, upgraded))
    assertEquals(emptyList<HelmObject>(), Helm.removed(deployed, listOf(HelmObject("policy/v1beta1", "PodDisruptionBudget", null, "shop")), null))
  }

  @Test
  fun onlyADeployedRevisionIsWhatTheNextUpgradeStartsFrom() {
    val failed = releases(stored("shop", "1", "deployed"), stored("shop", "2", "failed")).single()
    assertEquals(emptyList<HelmObject>(), Helm.removed(failed, listOf(HelmObject("policy/v1beta1", "PodDisruptionBudget", null, "shop")), upgraded))
  }

  @Test
  fun aReleaseWithRemovedApisSaysTheCommandThatRewritesThem() {
    val budget = HelmObject("policy/v1beta1", "PodDisruptionBudget", null, "shop")
    assertEquals("helm mapkubeapis shop --namespace apps", Helm.remap(deployed, listOf(budget)))
    val kept = release(revision(1, storage = HelmStorage.CONFIG_MAP))
    assertEquals("HELM_DRIVER=configmap helm mapkubeapis shop --namespace apps", Helm.remap(kept, listOf(budget)))
    // The plugin knows the APIs of Kubernetes only, and one it leaves is enough for the upgrade to fail.
    assertNull(Helm.remap(deployed, listOf(budget, HelmObject("example.com/v1alpha1", "Widget", null, "shop"))))
    assertNull(Helm.remap(deployed, emptyList()))
  }

  private fun revision(n: Int, uid: String = "uid-$n", storage: HelmStorage = HelmStorage.SECRET) = HelmRevision("apps", "shop", n, "superseded", null, storage, uid)

  private fun release(vararg revisions: HelmRevision) = Helm.fold(revisions.toList()).single()

  @Test
  fun aRevisionCarriesTheUidOfTheObjectThatStoresIt() {
    val item = HelmStored(HelmStoredMeta("sh.helm.release.v1.shop.v2", "apps", mapOf("owner" to "helm", "name" to "shop", "version" to "2", "status" to "superseded"), uid = "0a1b"))
    assertEquals("0a1b", Helm.revisions(listOf(item), HelmStorage.SECRET).single().uid)
  }

  @Test
  fun aSummaryIsKeyedByTheNameAndUidOfTheStoredObject() {
    assertEquals("sh.helm.release.v1.shop.v2/uid-2", Helm.summaryKey(revision(2)))
    // A release installed again under the same name stores new objects: its revisions are other ones.
    assertFalse(Helm.summaryKey(revision(2)) == Helm.summaryKey(revision(2, uid = "other")))
    assertNull(Helm.summaryKey(revision(2, uid = "")))
  }

  @Test
  fun theSummaryOfAPayloadIsItsChartAndStatus() {
    assertEquals(HelmSummary("demo", "1.0.0", "3.10", "deployed"), Helm.decode(secret, HelmStorage.SECRET).summary)
  }

  @Test
  fun readsTheOlderRevisionsFromTheNewest() {
    val r = release(revision(1), revision(4), revision(2), revision(3))
    assertEquals(listOf(3, 2, 1), Helm.olderToRead(r, emptySet()).map { it.revision })
  }

  @Test
  fun aRevisionWithAKnownSummaryIsNotReadAgain() {
    val r = release(revision(1), revision(2), revision(3), revision(4))
    val known = setOf(Helm.summaryKey(revision(3))!!, Helm.summaryKey(revision(4))!!)
    assertEquals(listOf(2, 1), Helm.olderToRead(r, known).map { it.revision })
    assertEquals(emptyList<HelmRevision>(), Helm.olderToRead(release(revision(1)), emptySet()))
  }

  @Test
  fun aRevisionWithoutAUidIsNotRead() {
    assertEquals(listOf(1), Helm.olderToRead(release(revision(3), revision(2, uid = ""), revision(1)), emptySet()).map { it.revision })
  }

  @Test
  fun aRevisionKeptInBothStoragesIsReadFromEach() {
    val r = release(revision(2), revision(1), revision(1, uid = "cm-1", storage = HelmStorage.CONFIG_MAP))
    assertEquals(listOf(HelmStorage.SECRET, HelmStorage.CONFIG_MAP), Helm.olderToRead(r, emptySet()).map { it.storage })
  }

  @Test
  fun summariesOfRevisionsTheClusterDroppedAreForgotten() {
    val demo = HelmSummary("demo", "1.0.0", "3.10", "superseded")
    val known = mapOf(Helm.summaryKey(revision(1))!! to demo, Helm.summaryKey(revision(2))!! to demo, "sh.helm.release.v1.gone.v1/x" to demo)
    assertEquals(setOf(Helm.summaryKey(revision(2))!!), Helm.keptSummaries(known, listOf(release(revision(2), revision(3)))).keys)
  }

  @Test
  fun aRevisionIsAsExpectedWhenDeployedOrSupersededBrokenWhenFailedAndUnderWayWhilePending() {
    for (status in listOf("deployed", "superseded", "uninstalled")) assertNull(status, Helm.pageHealth(status, stuck = false))
    assertEquals(PageHealth.FAIL, Helm.pageHealth("failed", stuck = false))
    assertEquals(PageHealth.PENDING, Helm.pageHealth("pending-upgrade", stuck = false))
    assertEquals(PageHealth.WARN, Helm.pageHealth("pending-upgrade", stuck = true))
    assertEquals(PageHealth.PENDING, Helm.pageHealth("uninstalling", stuck = false))
    assertEquals(PageHealth.WARN, Helm.pageHealth("uninstalling", stuck = true))
    assertEquals(PageHealth.PENDING, Helm.pageHealth("unknown", stuck = false))
  }

  @Test
  fun aFailedRevisionIsACriticalNoticeThatStartsAtTheCauseAndKeepsHelmsWordsWhole() {
    val description = "Upgrade \"shop\" failed: Deployment.apps \"shop\" is invalid: spec.selector: Invalid value: field is immutable"
    val n = Helm.failure(2, description)
    assertEquals(Tone.CRITICAL, n.tone)
    assertEquals(Presentation.EXPANDED, n.presentation)
    assertEquals("Revision 2 failed", n.title.en())
    assertEquals("Deployment.apps \"shop\" is invalid: spec.selector: Invalid value: field is immutable", n.body?.en())
    assertTrue(n.excerpt)
    assertEquals(description, n.detail?.en())
  }

  /** A storage object as a page reads it: [type] for a Secret, [labels] as Helm writes them. */
  private fun storage(kind: String, name: String, labels: Map<String, String>, type: String? = null): JsonObject =
    KubeClient.json
      .parseToJsonElement(
        buildString {
          append("""{"apiVersion":"v1","kind":"$kind","metadata":{"name":"$name","namespace":"apps","labels":{""")
          append(labels.entries.joinToString(",") { (k, v) -> "\"$k\":\"$v\"" })
          append("}}")
          type?.let { append(""","type":"$it"""") }
          append("}")
        }
      )
      .jsonObject

  private val helmLabels = mapOf("owner" to "helm", "name" to "web.front", "version" to "12", "status" to "superseded")

  @Test
  fun `a Secret of Helm stores a revision of its release`() {
    val r = Helm.storedRevision(secret, "Secret", "")!!
    assertEquals("helm-demo" to "shop", r.namespace to r.name)
    assertEquals(3, r.revision)
    assertEquals("deployed", r.status)
    assertEquals(HelmStorage.SECRET, r.storage)
  }

  @Test
  fun `a ConfigMap of Helm's configmap driver stores a revision, a release name with dots included`() {
    val r = Helm.storedRevision(storage("ConfigMap", "sh.helm.release.v1.web.front.v12", helmLabels), "ConfigMap", "")!!
    assertEquals("web.front", r.name)
    assertEquals(12, r.revision)
    assertEquals("superseded", r.status)
    assertEquals(HelmStorage.CONFIG_MAP, r.storage)
  }

  @Test
  fun `look-alikes store no revision`() {
    val name = "sh.helm.release.v1.web.front.v12"
    // A Secret under Helm's name but of another type.
    assertNull(Helm.storedRevision(storage("Secret", name, helmLabels, type = "Opaque"), "Secret", ""))
    // A ConfigMap under Helm's name that Helm did not label.
    assertNull(Helm.storedRevision(storage("ConfigMap", name, helmLabels - "owner"), "ConfigMap", ""))
    // Helm's labels and type on an object under another name.
    assertNull(Helm.storedRevision(storage("Secret", "web-front-v12", helmLabels, type = Helm.SECRET_TYPE), "Secret", ""))
    // Labels that name another release or revision than the object's name.
    assertNull(Helm.storedRevision(storage("Secret", name, helmLabels + ("version" to "11"), type = Helm.SECRET_TYPE), "Secret", ""))
    assertNull(Helm.storedRevision(storage("Secret", name, helmLabels + ("name" to "web"), type = Helm.SECRET_TYPE), "Secret", ""))
    // A name with no revision number.
    assertNull(Helm.storedRevision(storage("Secret", "sh.helm.release.v1.web.vx", emptyMap(), type = Helm.SECRET_TYPE), "Secret", ""))
    // Another kind, or a Secret of another group.
    assertNull(Helm.storedRevision(storage("Pod", name, helmLabels), "Pod", ""))
    assertNull(Helm.storedRevision(secret, "Secret", "example.com"))
  }

  @Test
  fun `a stored revision without its labels is in no release list, so it gets no link`() {
    assertNull(Helm.storedRevision(storage("Secret", "sh.helm.release.v1.web.v4", emptyMap(), type = Helm.SECRET_TYPE), "Secret", ""))
    assertNull(Helm.storedRevision(storage("Secret", "sh.helm.release.v1.web.v4", mapOf("name" to "web"), type = Helm.SECRET_TYPE), "Secret", ""))
  }

  @Test
  fun `the link to the release names it and the revision, short`() {
    val r = Helm.storedRevision(secret, "Secret", "")!!
    assertEquals("${r.name} v3", Helm.storedName(r))
    assertEquals("web.front v12", Helm.storedName(Helm.storedRevision(storage("ConfigMap", "sh.helm.release.v1.web.front.v12", helmLabels), "ConfigMap", "")!!))
  }
}
