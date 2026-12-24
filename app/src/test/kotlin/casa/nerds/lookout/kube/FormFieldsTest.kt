package casa.nerds.lookout.kube

import casa.nerds.lookout.text.English
import java.io.File
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    var fields = CreateForm.of(type, body)

    val draft get() = FormDraft(type, schema, body, fields)

    fun tap(label: String): List<CreateForm.Field> = FormFields.shortcuts(draft).first { it.label == label }.add(draft).map { FormCustoms.fit(type, it) }.also { fields = fields + it }

    fun pick(path: String, under: List<String>? = null): List<CreateForm.Field> = FormFields.add(draft, FormFields.search(schema, path, limit = 500).first { it.path == path }, under).also { fields = fields + it }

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
  fun twoVolumesOfOneNameAreToldApart() {
    val d = deployment
    val config = d.tap("volume configMap")
    val secret = d.tap("volume secret")
    val yaml = d.yaml(mapOf(config[0].id to "web", config[1].id to "/etc/web", secret[0].id to "web", secret[1].id to "/etc/tls"))
    val pod = (YamlCreate.read(yaml, null, "default") as CreateRead.Ok).objects.single().obj["spec"]!!.jsonObject["template"]!!.jsonObject["spec"]!!.jsonObject
    fun names(list: JsonElement) = list.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
    assertEquals(yaml, listOf("web", "web-2"), names(pod["volumes"]!!))
    assertEquals(yaml, listOf("web", "web-2"), names(pod["containers"]!!.jsonArray.first().jsonObject["volumeMounts"]!!))
  }

  @Test
  fun anEntryHalfTypedIsInTheYaml() {
    val c = Form("openapi/api__v1", "", "ConfigMap")
    val (_, first) = c.tap("data")
    val (_, second) = c.tap("data")
    val (key, _) = c.tap("data")
    val yaml = c.yaml(mapOf(first.id to "one", second.id to "two", key.id to "app.conf"))
    val data = (YamlCreate.read(yaml, null, "default") as CreateRead.Ok).objects.single().obj["data"]!!.jsonObject
    assertEquals(yaml, mapOf("<key>" to "one", "<key 2>" to "two", "app.conf" to ""), data.mapValues { it.value.jsonPrimitive.content })
  }

  @Test
  fun aTextThatIsNoValueOfItsFieldIsInTheYamlOfANewObject() {
    val d = deployment
    val replicas = d.fields.single { it.label == "replicas" }
    val free = CreateForm.Field(listOf("spec", "free"), "free", SchemaSkeleton.ValueType.YAML)
    val made = CreateForm.text(d.type, "shop", d.body, d.fields + free, mapOf(CreateForm.NAME.id to "web", replicas.id to "1.5", free.id to "x: [1"), English::of).text
    val spec = (YamlCreate.read(made, null, "default") as CreateRead.Ok).objects.single().obj["spec"]!!.jsonObject
    assertEquals(made, "1.5", spec["replicas"]!!.jsonPrimitive.content)
    assertEquals(made, "x: [1", spec["free"]!!.jsonPrimitive.content)
  }

  @Test
  fun theCoreApiGroupIsAnEmptyText() {
    val groups = CreateForm.Field(listOf("rules", "[0]", "apiGroups"), "apiGroups", SchemaSkeleton.ValueType.LIST)
    for (text in listOf("\"\", apps", "'', apps")) assertEquals("""["","apps"]""", CreateForm.value(groups, text).toString())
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

  private val ingress by lazy { Form("openapi/apis__networking.k8s.io__v1", "networking.k8s.io", "Ingress") }
  private val servicePort = "spec.rules[].http.paths[].backend.service.port"

  @Test
  fun aPortByNameIsFoundWhereTheFormIsAndStandsBesideItsNumber() {
    val i = ingress
    val number = i.fields.single { it.label == "port.number" }
    assertEquals("$servicePort.name", FormFields.search(i.schema, "port.name", held = FormFields.held(i.schema, i.body, i.fields)).first().path)
    val elsewhere = FormFields.add(i.draft, FormFields.search(i.schema, "defaultBackend port.name").first()).single()
    assertEquals("defaultBackend.service.port.name", elsewhere.label)
    val before = i.fields
    val name = i.pick("$servicePort.name").single()
    assertEquals("port.name", name.label)
    val order = CreateForm.ordered(before, listOf(name)).first
    assertEquals(order.indexOf(number) + 1, order.indexOf(name))
    val run = CreateForm.runs(order).single { it.under != null }
    assertEquals("rules › paths", run.under)
    assertEquals(setOf("service.name", "port.number", "port.name", "path", "pathType"), run.fields.map { it.label }.toSet())
    val host = i.pick("spec.rules[].host").single()
    assertEquals(host, CreateForm.ordered(before, listOf(host)).first.last())
  }

  @Test
  fun anItemWithAllItsFieldsTakesNoMore() {
    val i = ingress
    val root = i.tap("tls").first().group!!.root!!
    assertFalse(FormFields.takesMore(i.schema, i.body, i.fields, root))
    assertTrue(FormFields.takesMore(i.schema, i.body, i.fields.filterNot { it.path.last() == "secretName" }, root))
    val d = deployment
    assertTrue(FormFields.takesMore(d.schema, d.body, d.fields, d.tap("env").first().group!!.root!!))
  }

  @Test
  fun aPortIsSaidByNameOrByNumber() {
    val i = ingress
    val number = i.fields.single { it.label == "port.number" }
    val name = i.pick("$servicePort.name").single()
    assertEquals(CreateForm.Problem.EMPTY, CreateForm.problem(number, i.fields, emptyMap()))
    val named = mapOf(name.id to "http")
    assertEquals(null, CreateForm.problem(number, i.fields, named))
    assertEquals(CreateForm.Problem.EITHER, CreateForm.problem(number, i.fields, named + (number.id to "80")))
    val yaml = i.yaml(named)
    assertTrue(yaml, "name: http" in yaml && "number:" !in yaml)
    assertTrue("number: 80" in i.yaml(mapOf(number.id to "80")))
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
    val ref = FormFields.add(d.draft, under.first(), root)
    assertTrue("${ref.map { it.path }}", ref.isNotEmpty() && ref.all { it.path.subList(0, root.size) == root })
  }

  @Test
  fun aKindWithoutPodsOffersFieldsOfItsSpec() {
    val s = Form("openapi/api__v1", "", "Service")
    val offered = FormFields.shortcuts(s.draft).map { it.label }
    assertTrue("$offered", offered.isNotEmpty())
    assertTrue(FormFields.search(s.schema, "sessionAffinity").first().path == "spec.sessionAffinity")
  }

  @Test
  fun aConfigMapTakesItsFilesOneByOne() {
    val c = Form("openapi/api__v1", "", "ConfigMap")
    val (key, value) = c.tap("data")
    assertTrue(value.long)
    val yaml = c.yaml(mapOf(key.id to "app.conf", value.id to "a: 1\nb: 2\n"))
    assertTrue(yaml, "data:\n  app.conf: |\n    a: 1\n    b: 2\n" in yaml)
    val read = YamlCreate.read(yaml, null, "default") as CreateRead.Ok
    assertEquals("a: 1\nb: 2\n", read.objects.single().obj["data"]!!.jsonObject["app.conf"]!!.jsonPrimitive.content)
  }

  @Test
  fun everyFieldOfEveryKindOfTheDemoCanBeAdded() {
    var tried = 0
    for (file in File("src/main/assets/demo/schemas/openapi").listFiles()!!.sortedBy { it.name }) {
      val text = read("openapi/" + file.name.removeSuffix(".json.gz"))
      for (type in ResourceTypes.searchable) {
        val schema = KindSchemas.fromOpenApi(OpenApiIndex.of(text)!!, type.group, type.version, type.kind) ?: continue
        val body = SchemaSkeleton.fromOpenApi(Json.parseToJsonElement(text).jsonObject, type.group, type.version, type.kind)!!
        val fields = CreateForm.of(type, body)
        val held = FormFields.held(schema, body, fields)
        for (entry in FormFields.search(schema, "", held = held, limit = 60)) {
          val added = FormFields.add(FormDraft(type, schema, body, fields), entry)
          assertTrue("${type.kind} ${entry.path}", added.isNotEmpty() || fields.any { FormFields.schemaPath(it.path).startsWith(entry.path) })
          assertEquals("${type.kind} ${entry.path}", added.map { it.id }.distinct(), added.map { it.id })
          tried++
        }
      }
    }
    assertTrue("$tried", tried > 200)
  }

  @Test
  fun aListOfTextsAndFreeYamlAreWrittenAsTheyAre() {
    val d = Form("openapi/apis__apps__v1", "apps", "Deployment")
    val args = d.pick("spec.template.spec.affinity.nodeAffinity.requiredDuringSchedulingIgnoredDuringExecution").last()
    val text = if (args.type == SchemaSkeleton.ValueType.YAML) "- a: 1\n  b: [x, y]" else "x"
    val yaml = d.yaml(mapOf(args.id to text))
    assertTrue(yaml, YamlCreate.read(yaml, null, "default") is CreateRead.Ok)
    val list = CreateForm.Field(listOf("spec", "list"), "list", SchemaSkeleton.ValueType.LIST)
    val free = CreateForm.Field(listOf("spec", "free"), "free", SchemaSkeleton.ValueType.YAML)
    val made = CreateForm.text(d.type, "shop", d.body, listOf(CreateForm.NAME, list, free), mapOf(CreateForm.NAME.id to "web", list.id to "a, b,", free.id to "x: 1\nzones:\n- z"), English::of).text
    val spec = (YamlCreate.read(made, null, "default") as CreateRead.Ok).objects.single().obj["spec"]!!.jsonObject
    assertEquals("""["a","b"]""", spec["list"].toString())
    assertEquals("""{"x":1,"zones":["z"]}""", spec["free"].toString())
    assertEquals(CreateForm.Problem.NOT_YAML, CreateForm.problem(free, "x: [1"))
  }
}
