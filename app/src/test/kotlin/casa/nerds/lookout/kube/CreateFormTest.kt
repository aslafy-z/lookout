package casa.nerds.lookout.kube

import casa.nerds.lookout.kube.CreateForm.Problem
import casa.nerds.lookout.kube.SchemaSkeleton.ValueType
import casa.nerds.lookout.text.English
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The form of a new object, on the schemas `SchemaSkeletonTest` reads. */
class CreateFormTest {
  @Test
  fun anOptionalFieldStandsUnderTheOneItCompletes() {
    fun field(path: String, optional: Boolean = false) = CreateForm.Field(path.split('.'), path, SchemaSkeleton.ValueType.TEXT, optional = optional)
    val parent = field("spec.parentRefs.[0].name")
    val port = field("spec.rules.[0].backendRefs.[0].port")
    val replicas = field("spec.replicas", optional = true)
    val namespace = field("spec.parentRefs.[0].namespace", optional = true)
    val hostname = field("spec.hostname", optional = true)
    val order = CreateForm.ordered(listOf(CreateForm.NAME, CreateForm.NAMESPACE, parent, port, replicas), listOf(hostname, namespace))
    assertEquals(listOf(CreateForm.NAME, CreateForm.NAMESPACE, parent, namespace, port), order.first)
    assertEquals(listOf(replicas, hostname), order.rest)
  }

  private fun resource(path: String): JsonObject = KubeClient.json.parseToJsonElement(javaClass.getResource(path)!!.readText()).jsonObject

  private fun body(type: ResourceType): SchemaSkeleton.Node.Fields {
    val file = if (type.group.isEmpty()) "api_${type.version}" else "apis_${type.group}_${type.version}"
    return SchemaSkeleton.fromOpenApi(resource("/openapi/$file.json"), type.group, type.version, type.kind)!!
  }

  private fun type(kind: String) = ResourceTypes.forKind(kind) ?: ResourceType(kind, "rbac.authorization.k8s.io", "v1", kind.lowercase() + "s", true)

  private fun fields(kind: String) = CreateForm.of(type(kind), body(type(kind)))

  /** The fields as the page shows them: label, type, `?` on an optional one. */
  private fun drawn(kind: String) = fields(kind).map { "${it.label} ${it.type.word}" + (if (it.optional) "?" else "") + it.default?.let { d -> " = $d" }.orEmpty() }

  private fun text(kind: String, vararg typed: Pair<String, String>): String {
    val fields = fields(kind)
    val ids = typed.associate { (label, value) -> fields.single { it.label == label }.id to value }
    return CreateForm.text(type(kind), "shop", body(type(kind)), fields, ids, English::of).text.lines().filterNot { it.trim().startsWith("#") }.joinToString("\n")
  }

  @Test
  fun aDeploymentAsksForItsNameAndImageThenWhatIsOptional() {
    assertEquals(listOf("name string", "image string", "replicas int? = 1"), drawn("Deployment"))
  }

  @Test
  fun theNameOfAWorkloadIsItsLabelItsSelectorAndItsContainer() {
    assertEquals(
      """
      |apiVersion: apps/v1
      |kind: Deployment
      |metadata:
      |  name: web.v2
      |  namespace: shop
      |spec:
      |  selector:
      |    matchLabels:
      |      app: web.v2
      |  template:
      |    metadata:
      |      labels:
      |        app: web.v2
      |    spec:
      |      containers:
      |      - image: nginx:1.27
      |        name: web-v2
      |  replicas: 2
      |"""
        .trimMargin(),
      text("Deployment", "name" to "web.v2", "image" to " nginx:1.27 ", "replicas" to "2"),
    )
  }

  @Test
  fun anHttpRouteTellsItsNamesApart() {
    val labels = CreateForm.of(HTTP_ROUTE, body(HTTP_ROUTE)).map { it.label }
    assertEquals(listOf("name", "parentRefs.name", "backendRefs.name", "backendRefs.port"), labels)
  }

  @Test
  fun aBindingAsksForTheRoleAndForWhoGetsIt() {
    assertEquals(listOf("name", "roleRef.kind", "roleRef.name", "subjects.kind", "subjects.name"), fields("RoleBinding").map { it.label })
    assertEquals(listOf(listOf("ClusterRole", "Role"), listOf("User", "Group", "ServiceAccount")), fields("RoleBinding").map { it.choices }.filter { it.isNotEmpty() })
    val role = CreateForm.Field(listOf("roleRef", "kind"), "kind", ValueType.TEXT)
    assertEquals("one for the whole cluster gives no Role of a namespace", listOf("ClusterRole"), FormCustoms.fit(type("ClusterRoleBinding"), role).choices)
    assertEquals(
      """
      |apiVersion: rbac.authorization.k8s.io/v1
      |kind: RoleBinding
      |metadata:
      |  name: anna-edits
      |  namespace: shop
      |roleRef:
      |  apiGroup: rbac.authorization.k8s.io
      |  kind: ClusterRole
      |  name: edit
      |subjects:
      |- kind: User
      |  name: anna
      |"""
        .trimMargin(),
      text("RoleBinding", "name" to "anna-edits", "roleRef.kind" to "ClusterRole", "roleRef.name" to "edit", "subjects.kind" to "User", "subjects.name" to "anna"),
    )
  }

  @Test
  fun everyFieldOfAFormHasALabelOfItsOwn() {
    for (kind in listOf("Deployment", "StatefulSet", "DaemonSet", "Pod", "Service", "PersistentVolumeClaim", "Job", "CronJob", "Ingress", "RoleBinding")) {
      val labels = fields(kind).map { it.label }
      assertEquals("$kind: $labels", labels.distinct(), labels)
      assertTrue("$kind: $labels", labels.none { it.isEmpty() })
    }
  }

  @Test
  fun whatIsTypedIsReadBackAsOneObjectWithoutAHint() {
    for (kind in listOf("Deployment", "Service", "PersistentVolumeClaim", "CronJob", "Ingress")) {
      val fields = fields(kind)
      val typed = fields.associate { f -> f.id to (f.choices.firstOrNull() ?: if (f.type == ValueType.INTEGER) "80" else "a") }
      val made = CreateForm.text(type(kind), "shop", body(type(kind)), fields, typed, English::of)
      assertEquals(kind, emptyMap<String, SchemaSkeleton.Hint>(), made.hints)
      val read = YamlCreate.read(made.text, null, "default")
      assertEquals("$kind: $read", 1, (read as CreateRead.Ok).objects.size)
    }
  }

  @Test
  fun aNamespaceIsAskedOnlyWhenTheScreenNamesNone() {
    val deployment = type("Deployment")
    val fields = CreateForm.of(deployment, body(deployment), asksNamespace = true)
    assertEquals(listOf("name", "namespace", "image", "replicas"), fields.map { it.label })
    fun made(vararg typed: Pair<CreateForm.Field, String>) = CreateForm.text(deployment, null, body(deployment), fields, typed.associate { (f, v) -> f.id to v }, English::of).text
    assertTrue("\n  namespace: shop\n" in made(CreateForm.NAMESPACE to "shop"))
    assertTrue("namespace:" !in made(CreateForm.NAME to "web"))
    val namespace = type("Namespace")
    assertEquals(listOf(CreateForm.NAME), CreateForm.of(namespace, SchemaSkeleton.Node.Fields(emptyList()), asksNamespace = true))
  }

  @Test
  fun aNumberGoesAsANumberAndTextThatLooksLikeOneAsText() {
    assertTrue(text("Service", "name" to "123", "ports.port" to "80").let { "name: \"123\"" in it && "port: 80\n" in it })
  }

  @Test
  fun aFieldLeftEmptyKeepsItsHintForTheYaml() {
    val fields = fields("Deployment")
    val made = CreateForm.text(type("Deployment"), "shop", body(type("Deployment")), fields, mapOf(CreateForm.NAME.id to "web"), English::of)
    assertEquals(listOf("image"), made.hints.values.map { it.field })
  }

  @Test
  fun aFieldSaysWhatKeepsItFromBeingSent() {
    val (name, _, replicas) = fields("Deployment")
    assertEquals(Problem.EMPTY, CreateForm.problem(name, " "))
    assertNull(CreateForm.problem(replicas, ""))
    assertEquals(Problem.NOT_A_NUMBER, CreateForm.problem(replicas, "two"))
    assertNull(CreateForm.problem(replicas, "2"))
  }

  @Test
  fun aKindThatAsksForNothingHasAFormWithItsName() {
    for (kind in listOf("ConfigMap", "Secret", "Namespace")) assertEquals(kind, listOf(CreateForm.NAME), CreateForm.of(type(kind), SchemaSkeleton.Node.Fields(emptyList())))
    assertTrue(CreateForm.secret(type("Secret")))
    assertTrue(!CreateForm.secret(type("ConfigMap")))
  }

  @Test
  fun aBuiltInKindOffersTheValuesTheServerTakes() {
    val service = fields("Service").first { it.label == "type" }
    assertEquals(listOf("ClusterIP", "NodePort", "LoadBalancer"), service.choices)
    assertEquals("ClusterIP", service.default)
    assertTrue(fields("PersistentVolumeClaim").first { "accessModes" in it.path }.choices.isNotEmpty())
  }

  private companion object {
    val HTTP_ROUTE = ResourceType("HTTPRoute", "gateway.networking.k8s.io", "v1", "httproutes", namespaced = true)
  }
}
