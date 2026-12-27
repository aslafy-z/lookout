package casa.nerds.lookout.kube

import casa.nerds.lookout.kube.CreateForm.Field
import casa.nerds.lookout.kube.SchemaSkeleton.ValueType
import org.junit.Assert.assertEquals
import org.junit.Test

class FormNamesTest {
  private fun field(path: String) = Field(path.split('.'), path.split('.').filterNot { it.startsWith("[") }.takeLast(2).joinToString("."), ValueType.TEXT)

  private fun type(kind: String, group: String) = ResourceType(kind, group, "v1", kind.lowercase() + "s", namespaced = true)

  private fun named(type: ResourceType, path: String) = FormNames.of(type, field(path)).map { it.kind }

  private val route = type("HTTPRoute", "gateway.networking.k8s.io")
  private val parent = field("spec.parentRefs.[0].name")

  @Test
  fun theNamespacesOfTheAccessAreOfferedWhereTheirListIsRefused() {
    val found = listOf(IndexedObject("Pod", "web", "web-0"), IndexedObject("ConfigMap", "web", "conf"))
    val held = AccessView(everyNamespace = false, namespaces = listOf("shop", "web"), nodes = false, refused = setOf(Listed.PODS, Listed.NAMESPACES))
    assertEquals("shop holds nothing yet", listOf("shop", "web"), FormNames.namespaces(found, held).map { it.text })
    assertEquals(listOf("web"), FormNames.namespaces(found, null).map { it.text })
    val whole = AccessView(everyNamespace = true, namespaces = listOf("typo"), nodes = true)
    assertEquals("their list is read", listOf("media", "web"), FormNames.namespaces(found + IndexedObject("Namespace", null, "media"), whole).map { it.text })
  }

  @Test
  fun aFieldOfAPodNamesWhatItReads() {
    val deployment = ResourceTypes.forKind("Deployment")!!
    val pod = "spec.template.spec"
    assertEquals(listOf("PersistentVolumeClaim"), named(deployment, "$pod.volumes.[0].persistentVolumeClaim.claimName"))
    assertEquals(listOf("ConfigMap"), named(deployment, "$pod.volumes.[0].configMap.name"))
    assertEquals(listOf("Secret"), named(deployment, "$pod.containers.[0].env.[0].valueFrom.secretKeyRef.name"))
    assertEquals(listOf("ServiceAccount"), named(deployment, "$pod.serviceAccountName"))
    assertEquals(emptyList<String>(), named(deployment, "$pod.containers.[0].name"))
    assertEquals(emptyList<String>(), named(deployment, "$pod.containers.[0].image"))
  }

  @Test
  fun aKindOfAnIntegrationNamesItsOwn() {
    assertEquals(listOf("Gateway"), named(route, "spec.parentRefs.[0].name"))
    assertEquals(listOf("Service"), named(route, "spec.rules.[0].backendRefs.[0].name"))
    val certificate = type("Certificate", "cert-manager.io")
    assertEquals(listOf("ClusterIssuer", "Issuer"), named(certificate, "spec.issuerRef.name"))
    // The Secret a Certificate names is the one it makes.
    assertEquals(emptyList<String>(), named(certificate, "spec.secretName"))
    assertEquals(listOf("AppProject"), named(type("Application", "argoproj.io"), "spec.project"))
    val external = type("ExternalSecret", "external-secrets.io")
    for (path in listOf("spec.secretStoreRef.name", "spec.data.[0].sourceRef.storeRef.name")) assertEquals(path, listOf("ClusterSecretStore", "SecretStore"), named(external, path))
    val ingressRoute = type("IngressRoute", "traefik.io")
    assertEquals(listOf("Service", "TraefikService"), named(ingressRoute, "spec.routes.[0].services.[0].name"))
    assertEquals(listOf("Middleware"), named(ingressRoute, "spec.routes.[0].middlewares.[0].name"))
    assertEquals(listOf("Secret"), named(ingressRoute, "spec.tls.secretName"))
    assertEquals(listOf("Secret"), named(type("Middleware", "traefik.io"), "spec.basicAuth.secret"))
    assertEquals(emptyList<String>(), named(type("Application", "example.com"), "spec.project"))
    assertEquals(listOf("Namespace"), named(type("Application", "example.com"), "spec.destination.namespace"))
  }

  @Test
  fun aGatewayOfAnotherNamespaceFillsItsNamespaceToo() {
    val found = listOf(IndexedObject("Gateway", "gateway", "main"), IndexedObject("Gateway", "shop", "own"))
    val offers = FormNames.offers(FormNames.of(route, parent).single(), found, "shop")
    assertEquals(listOf("own" to "", "main" to "gateway"), offers.map { it.text to it.about })
    val (texts, new) = FormNames.picked(parent, offers[1], listOf(parent))
    assertEquals(mapOf("spec.parentRefs.[0].name" to "main", "spec.parentRefs.[0].namespace" to "gateway"), texts)
    assertEquals(listOf("parentRefs.namespace"), new.map { it.label })
    // Back to one beside the route: the namespace is emptied, no field is added for it.
    assertEquals(mapOf("spec.parentRefs.[0].name" to "own", "spec.parentRefs.[0].namespace" to "") to emptyList<Field>(), FormNames.picked(parent, offers[0], listOf(parent) + new))
    assertEquals(mapOf("spec.parentRefs.[0].name" to "own") to emptyList<Field>(), FormNames.picked(parent, offers[0], listOf(parent)))
  }

  @Test
  fun aClaimIsOfTheSameNamespaceAndAProjectOfAny() {
    val found = listOf(IndexedObject("X", "shop", "a"), IndexedObject("X", "other", "b"))
    assertEquals(listOf("a"), FormNames.offers(Named("X"), found, "shop").map { it.text })
    assertEquals(listOf("a", "b"), FormNames.offers(Named("X", reach = Named.Reach.ANY), found, "shop").map { it.text })
    assertEquals(emptyMap<String, String>(), FormNames.offers(Named("X", reach = Named.Reach.ANY), found, "shop").last().sets)
  }

  @Test
  fun typingNarrowsTheNamesUntilOneIsWhole() {
    val names = listOf("home", "media", "monitoring").map { Offer(it) }
    assertEquals(listOf("media", "home"), FormNames.matching(names, "me").map { it.text })
    assertEquals(emptyList<Offer>(), FormNames.matching(names, "media"))
    // The name alone does not say its namespace: it is still there to pick.
    val main = Offer("main", "gateway", mapOf("namespace" to "gateway"))
    assertEquals(listOf(main), FormNames.matching(listOf(main), "main"))
  }

  @Test
  fun anIssuerSetsItsKind() {
    val cluster = FormNames.of(type("Certificate", "cert-manager.io"), field("spec.issuerRef.name")).first()
    val offer = FormNames.offers(cluster, listOf(IndexedObject("ClusterIssuer", null, "letsencrypt")), "shop").single()
    assertEquals(Offer("letsencrypt", "ClusterIssuer", mapOf("kind" to "ClusterIssuer")), offer)
  }

  @Test
  fun aBindingNamesTheRolesOfItsNamespaceAndOfTheCluster() {
    val role = field("roleRef.name")
    val binding = FormNames.of(type("RoleBinding", "rbac.authorization.k8s.io"), role)
    assertEquals(listOf("ClusterRole", "Role"), binding.map { it.kind })
    assertEquals(listOf("ClusterRole"), named(type("ClusterRoleBinding", "rbac.authorization.k8s.io"), "roleRef.name"))
    val shared = listOf("system:node", "view", "edit").map { IndexedObject("ClusterRole", null, it) }
    val offers = FormNames.offers(binding.first(), shared, "shop") + FormNames.offers(binding.last(), listOf(IndexedObject("Role", "shop", "deployer"), IndexedObject("Role", "other", "reader")), "shop")
    assertEquals(listOf("edit" to "ClusterRole", "view" to "ClusterRole", "system:node" to "ClusterRole", "deployer" to "Role"), offers.map { it.text to it.about })
    assertEquals(mapOf("roleRef.name" to "deployer", "roleRef.kind" to "Role"), FormNames.picked(role, offers.last(), listOf(role, field("roleRef.kind"))).first)
  }

  @Test
  fun theAccountABindingNamesSaysItsNamespaceEvenBesideIt() {
    val who = field("subjects.[0].name")
    val account = FormNames.of(type("ClusterRoleBinding", "rbac.authorization.k8s.io"), who).single()
    val offers = FormNames.offers(account, listOf(IndexedObject("ServiceAccount", "ci", "runner"), IndexedObject("ServiceAccount", "shop", "web")), "shop")
    assertEquals(listOf("web" to "ServiceAccount", "runner" to "ci"), offers.map { it.text to it.about })
    val (texts, new) = FormNames.picked(who, offers.first(), listOf(who, field("subjects.[0].kind")))
    assertEquals(mapOf("subjects.[0].name" to "web", "subjects.[0].kind" to "ServiceAccount", "subjects.[0].namespace" to "shop"), texts)
    assertEquals(listOf("subjects.namespace"), new.map { it.label })
  }

  @Test
  fun aPortIsOfferedFromTheServiceNamedBesideIt() {
    val ingress = ResourceTypes.forKind("Ingress")!!
    val service = "spec.rules.[0].http.paths.[0].backend.service"
    val typed = mapOf("$service.name" to "kener")
    assertEquals(PortOf("kener", null, byName = false), FormNames.port(ingress, field("$service.port.number")) { typed[it].orEmpty() })
    assertEquals(PortOf("kener", null, byName = true), FormNames.port(ingress, field("$service.port.name")) { typed[it].orEmpty() })
    assertEquals(null, FormNames.port(ingress, field("$service.port.number")) { "" })
    assertEquals(null, FormNames.port(ingress, field("$service.name")) { typed[it].orEmpty() })
    val ports = FormNames.portsOf(KubeClient.json.parseToJsonElement("""{"spec":{"ports":[{"name":"http","port":80},{"port":9090}]}}""") as kotlinx.serialization.json.JsonObject)
    assertEquals(listOf(Offer("80", "http"), Offer("9090", "")), FormNames.ports(ports, byName = false))
    assertEquals(listOf(Offer("http", "80")), FormNames.ports(ports, byName = true))
  }
}
