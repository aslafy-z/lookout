package casa.nerds.lookout.kube

import casa.nerds.lookout.text.English
import java.io.File
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Against the whole schemas the demo cluster serves, as a real API server gives them. */
class FormFieldsTest {

  private fun read(path: String) = GZIPInputStream(File("src/main/assets/demo/schemas/$path.json.gz").inputStream()).bufferedReader().use { it.readText() }

  private inner class Form(file: String, group: String, kind: String) {
    val type = ResourceTypes.forKind(kind)!!
    private val text = read(file)
    val schema = KindSchemas.fromOpenApi(OpenApiIndex.of(text)!!, group, "v1", kind)!!
    val body = SchemaSkeleton.fromOpenApi(Json.parseToJsonElement(text).jsonObject, group, "v1", kind)!!
    var fields = CreateForm.of(type, body)!!

    fun tap(label: String): List<CreateForm.Field> = FormFields.add(type, schema, body, fields, FormFields.shortcuts(type, schema, fields).first { it.label == label }).also { fields = fields + it }

    fun pick(path: String, under: List<String>? = null): List<CreateForm.Field> = FormFields.add(schema, body, fields, FormFields.search(schema, path, limit = 500).first { it.path == path }, under).also { fields = fields + it }

    fun yaml(typed: Map<String, String>) = CreateForm.text(type, "shop", body, fields, typed + (CreateForm.NAME.id to "web"), English::of).text
  }

  private val deployment by lazy { Form("openapi/apis__apps__v1", "apps", "Deployment") }

  private fun labels(fields: List<CreateForm.Field>) = fields.map { it.label + if (it.optional) "?" else "" }

  @Test
  fun aVariableAPortAProbeAndAVolumeAreWrittenInTheContainer() {
    val d = deployment
    val env = d.tap("env")
    assertEquals(listOf("name", "value?"), labels(env))
    val second = d.tap("env")
    val port = d.tap("ports")
    assertTrue("containerPort" in labels(port))
    val resources = d.tap("resources")
    val probe = d.tap("readinessProbe")
    val claim = d.tap("volume pvc")
    val typed =
      mapOf(
        env[0].id to "LOG", env[1].id to "debug", second[0].id to "PORT", second[1].id to "8080", port.first { it.label == "containerPort" }.id to "8080",
        resources.first { it.label == "limits.memory" }.id to "256Mi", probe[0].id to "/healthz", probe[1].id to "8080", claim[0].id to "data", claim[1].id to "/data",
      )
    val yaml = d.yaml(typed)
    for (part in listOf("env:", "- name: LOG", "value: debug", "- name: PORT", "containerPort: 8080", "limits:", "memory: 256Mi", "path: /healthz", "port: 8080", "claimName: data", "mountPath: /data")) assertTrue("$part in\n$yaml", part in yaml)
    // A variable is text even when it reads as a number, and a limit left empty is not written.
    assertTrue(yaml, Regex("value: [\"']8080[\"']").containsMatchIn(yaml))
    assertTrue(yaml, "cpu" !in yaml && "requests" !in yaml)
    assertEquals(yaml, 2, Regex("name: data\\b").findAll(yaml).count())
  }

  @Test
  fun aRemovedItemLeavesNoHole() {
    val d = deployment
    val first = d.tap("env")
    val second = d.tap("env")
    d.fields = d.fields - first.toSet()
    val third = d.tap("env")
    assertTrue(third[0].id != second[0].id)
    val yaml = d.yaml(mapOf(second[0].id to "B", third[0].id to "C"))
    assertTrue(yaml, Regex("env:\\n\\s+- name: B\\n\\s+- name: C\\n").containsMatchIn(yaml))
  }

  @Test
  fun aFieldIsFoundByItsNameAndAddedWhereItBelongs() {
    val d = deployment
    assertEquals("spec.template.spec.nodeSelector", FormFields.search(d.schema, "nodeSelector").first().path)
    assertEquals("spec.template.spec.containers[].imagePullPolicy", FormFields.search(d.schema, "containers imagePullP").first().path)
    assertTrue(FormFields.search(d.schema, "status").none { it.path.startsWith("status") })
    val node = d.pick("spec.template.spec.nodeSelector")
    assertEquals(listOf("key", "value"), node.map { it.label })
    val pull = d.pick("spec.template.spec.containers[].imagePullPolicy").single()
    assertEquals(emptyList<CreateForm.Field>(), d.pick("spec.template.spec.containers[].imagePullPolicy"))
    val yaml = d.yaml(mapOf(node[0].id to "kubernetes.io/arch", node[1].id to "arm64", pull.id to "Always"))
    assertTrue(yaml, Regex("nodeSelector:\\n\\s+kubernetes.io/arch: arm64\\n").containsMatchIn(yaml))
    assertTrue(yaml, "imagePullPolicy: Always" in yaml && yaml.split("- ").count { "image:" in it } <= 1)
  }

  @Test
  fun whatTheFormHoldsAlreadyIsNotOfferedAgain() {
    val d = deployment
    d.tap("env")
    fun offered(query: String) = FormFields.search(d.schema, query, held = FormFields.held(d.schema, d.body, d.fields), limit = 500).map { it.path }
    assertTrue("spec.replicas" !in offered("replicas"))
    assertTrue("spec.template" !in offered("template"))
    assertTrue("spec.strategy" in offered("strategy"))
    // A list takes more items.
    assertTrue("spec.template.spec.containers[].env" in offered("env"))
  }

  @Test
  fun twoEntriesOfAMapCannotHaveOneKey() {
    val d = deployment
    val a = d.pick("spec.template.spec.nodeSelector")
    val b = d.pick("spec.template.spec.nodeSelector")
    val typed = mapOf(a[0].id to "x", b[0].id to "x")
    assertEquals(CreateForm.Problem.TWICE, CreateForm.problem(b[0], d.fields, typed))
    assertEquals(null, CreateForm.problem(b[0], d.fields, typed + (b[0].id to "y")))
  }

  @Test
  fun anItemTakesMoreOfItsOwnFields() {
    val d = deployment
    d.tap("env")
    val second = d.tap("env")
    val root = second[0].group!!.root!!
    val under = FormFields.search(d.schema, "secretKeyRef", FormFields.schemaPath(root))
    val ref = FormFields.add(d.schema, d.body, d.fields, under.first(), root)
    assertTrue("${ref.map { it.path }}", ref.isNotEmpty() && ref.all { it.path.subList(0, root.size) == root })
  }

  @Test
  fun aKindWithoutPodsOffersFieldsOfItsSpec() {
    val s = Form("openapi/api__v1", "", "Service")
    val offered = FormFields.shortcuts(s.type, s.schema, s.fields).map { it.label }
    assertTrue("$offered", offered.isNotEmpty())
    assertTrue(FormFields.search(s.schema, "sessionAffinity").first().path == "spec.sessionAffinity")
  }
}
