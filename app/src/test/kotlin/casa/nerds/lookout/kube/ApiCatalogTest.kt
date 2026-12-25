package casa.nerds.lookout.kube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiCatalogTest {

  private fun json(text: String) = Json.decodeFromString(JsonObject.serializer(), text)

  private val aggregated =
    json(
      """
      {"kind":"APIGroupDiscoveryList","apiVersion":"apidiscovery.k8s.io/v2","items":[
        {"metadata":{"name":"apps"},"versions":[{"version":"v1","resources":[
          {"resource":"deployments","responseKind":{"group":"","version":"","kind":"Deployment"},"scope":"Namespaced","singularResource":"deployment","verbs":["get","list","watch"],"shortNames":["deploy"]}
        ]}]},
        {"metadata":{"name":"cert-manager.io"},"versions":[{"version":"v1","resources":[
          {"resource":"certificates","responseKind":{"kind":"Certificate"},"scope":"Namespaced","singularResource":"certificate","verbs":["list"],"shortNames":["cert","certs"],"categories":["cert-manager"]},
          {"resource":"clusterissuers","responseKind":{"kind":"ClusterIssuer"},"scope":"Cluster","singularResource":"clusterissuer","verbs":["list"]}
        ]},{"version":"v1beta1","resources":[]}]},
        {"metadata":{"name":"other.example.com"},"versions":[{"version":"v1","resources":[
          {"resource":"certificates","responseKind":{"kind":"Certificate"},"scope":"Namespaced","singularResource":"certificate","verbs":["list"]},
          {"resource":"tokenreviews","responseKind":{"kind":"TokenReview"},"scope":"Cluster","verbs":["create"]}
        ]}]}
      ]}
      """
    )

  private val catalog = ApiCatalog(ApiCatalog.fromAggregated(aggregated)!!)

  @Test
  fun readsListableKindsInThePreferredVersion() {
    assertEquals(listOf("Deployment", "Certificate", "ClusterIssuer", "Certificate"), catalog.kinds.map { it.kind })
    val issuer = catalog.kinds.single { it.kind == "ClusterIssuer" }
    assertEquals(ResourceType("ClusterIssuer", "cert-manager.io", "v1", "clusterissuers", namespaced = false), issuer.type)
  }

  @Test
  fun aKindHasTheCategoriesTheClusterGivesIt() {
    assertEquals(listOf("cert-manager"), catalog.resolve("cert")!!.categories)
    assertEquals(emptyList<String>(), catalog.resolve("deploy")!!.categories)
    val listed = ApiCatalog.fromResourceList("s3.aws.m.example.org", "v1beta1", json("""{"resources":[{"name":"buckets","kind":"Bucket","namespaced":true,"verbs":["list"],"categories":["crossplane","managed"]}]}"""))
    assertEquals(listOf("crossplane", "managed"), listed.single().categories)
  }

  @Test
  fun aLinkKindWordResolvesInItsGroup() {
    assertEquals("Certificate", catalog.resolve("Certificates", "other.example.com")!!.kind)
    assertEquals("other.example.com", catalog.resolve("certificate", "other.example.com")!!.type.group)
    assertEquals("ClusterIssuer", catalog.resolve("clusterissuers", "cert-manager.io")!!.kind)
    assertNull(catalog.resolve("clusterissuers", "other.example.com"))
  }

  @Test
  fun resolvesWhatPeopleType() {
    assertEquals("cert-manager.io", catalog.resolve("cert")!!.type.group)
    assertEquals("other.example.com", catalog.resolve("certificates.other.example.com")!!.type.group)
    assertTrue(catalog.resolve("deploy")!!.builtIn)
    assertNull(catalog.resolve("tokenreview"))
  }

  @Test
  fun anAmbiguousKindIsTypedByItsFullName() {
    val other = catalog.kinds.single { it.type.group == "other.example.com" }
    assertEquals("certificates.other.example.com", catalog.token(other))
    assertEquals("clusterissuer", catalog.token(catalog.kinds.single { it.kind == "ClusterIssuer" }))
    assertEquals("deploy", catalog.token(catalog.kinds.single { it.kind == "Deployment" }))
  }

  @Test
  fun aKindServedOnlyInAnOlderVersionIsListedWithEveryVersionItIsServedIn() {
    val doc =
      json(
        """
        {"kind":"APIGroupDiscoveryList","items":[
          {"metadata":{"name":"monitoring.coreos.com"},"versions":[
            {"version":"v1","resources":[{"resource":"servicemonitors","responseKind":{"kind":"ServiceMonitor"},"scope":"Namespaced","verbs":["list"]}]},
            {"version":"v1beta1","resources":[{"resource":"alertmanagerconfigs","responseKind":{"kind":"AlertmanagerConfig"},"scope":"Namespaced","verbs":["list"]}]},
            {"version":"v1alpha1","resources":[
              {"resource":"scrapeconfigs","responseKind":{"kind":"ScrapeConfig"},"scope":"Namespaced","verbs":["list"]},
              {"resource":"alertmanagerconfigs","responseKind":{"kind":"AlertmanagerConfig"},"scope":"Namespaced","verbs":["list"]}
            ]}
          ]}
        ]}
        """
      )
    val kinds = ApiCatalog.fromAggregated(doc)!!.associateBy { it.kind }
    assertEquals(listOf("ServiceMonitor", "AlertmanagerConfig", "ScrapeConfig"), kinds.keys.toList())
    assertEquals("v1alpha1", kinds.getValue("ScrapeConfig").type.version)
    assertEquals("v1beta1", kinds.getValue("AlertmanagerConfig").type.version)
    assertEquals(listOf("v1beta1", "v1alpha1"), kinds.getValue("AlertmanagerConfig").versions)
  }

  @Test
  fun anotherAnswerFallsBackToPerGroupDiscovery() {
    assertNull(ApiCatalog.fromAggregated(json("""{"kind":"APIGroupList","groups":[]}""")))
    val list = json("""{"resources":[{"name":"widgets","singularName":"widget","namespaced":true,"kind":"Widget","verbs":["list"]},{"name":"widgets/status","kind":"Widget","verbs":["get"]}]}""")
    assertEquals(listOf("widgets" to true), ApiCatalog.fromResourceList("example.com", "v1", list).map { it.type.plural to it.status })
  }

  @Test
  fun aPodIsResizedWhereTheClusterServesIt() {
    fun aggregated(subresources: String) =
      json("{\"kind\":\"APIGroupDiscoveryList\",\"items\":[{\"metadata\":{},\"versions\":[{\"version\":\"v1\",\"resources\":[{\"resource\":\"pods\",\"responseKind\":{\"kind\":\"Pod\"},\"scope\":\"Namespaced\",\"verbs\":[\"list\"],\"subresources\":[$subresources]}]}]}]}")
    fun list(more: String) = json("{\"resources\":[{\"name\":\"pods\",\"kind\":\"Pod\",\"namespaced\":true,\"verbs\":[\"list\"]}$more]}")
    assertTrue(ApiCatalog.fromAggregated(aggregated("{\"subresource\":\"log\",\"verbs\":[\"get\"]},{\"subresource\":\"resize\",\"verbs\":[\"patch\"]}"))!!.single().resizes)
    assertFalse(ApiCatalog.fromAggregated(aggregated("{\"subresource\":\"log\",\"verbs\":[\"get\"]}"))!!.single().resizes)
    assertTrue(ApiCatalog.fromResourceList("", "v1", list(",{\"name\":\"pods/resize\",\"kind\":\"Pod\",\"verbs\":[\"patch\"]}")).single().resizes)
    assertFalse(ApiCatalog.fromResourceList("", "v1", list("")).single().resizes)
    assertTrue(ApiCatalog.fromAggregated(aggregated("{\"subresource\":\"status\",\"verbs\":[\"get\"]}"))!!.single().status)
    assertFalse(ApiCatalog.fromAggregated(aggregated(""))!!.single().status)
  }

  @Test
  fun aKindKnowsEveryVersionItIsServedIn() {
    val doc =
      json(
        """
        {"kind":"APIGroupDiscoveryList","items":[
          {"metadata":{"name":"cilium.io"},"versions":[
            {"version":"v3","resources":[{"resource":"ciliumnetworkpolicies","responseKind":{"kind":"CiliumNetworkPolicy"},"scope":"Namespaced","verbs":["list"]}]},
            {"version":"v2","resources":[{"resource":"ciliumnetworkpolicies","responseKind":{"kind":"CiliumNetworkPolicy"},"scope":"Namespaced","verbs":["list"]}]}
          ]},
          {"metadata":{"name":"projectcalico.org"},"versions":[{"version":"v3","resources":[{"resource":"networkpolicies","responseKind":{"kind":"NetworkPolicy"},"scope":"Namespaced","verbs":["list"]}]}]},
          {"metadata":{"name":"networking.k8s.io"},"versions":[{"version":"v1","resources":[{"resource":"networkpolicies","responseKind":{"kind":"NetworkPolicy"},"scope":"Namespaced","verbs":["list"]}]}]}
        ]}
        """
      )
    val kinds = ApiCatalog(ApiCatalog.fromAggregated(doc)!!)
    val cilium = kinds.find("CiliumNetworkPolicy", "cilium.io")!!
    assertEquals("v3", cilium.type.version)
    assertEquals(listOf("v3", "v2"), cilium.versions)
    // Calico's NetworkPolicy has a group as long as Kubernetes's: the kind without a group is Kubernetes's.
    assertEquals("networking.k8s.io", kinds.find("NetworkPolicy", null)!!.type.group)
  }

  @Test
  fun everyKindOfAnIntegrationInTheIndexIsReadAtAVersionLookoutKnows() {
    for (t in ResourceTypes.integrationSearchable) assertTrue(t.toString(), KnownVersions.of(t.group, t.kind)?.versions?.contains(t.version) == true)
    assertEquals(ResourceTypes.integrationSearchable.map { it.group to it.plural }.distinct().size, ResourceTypes.integrationSearchable.size)
  }
}
