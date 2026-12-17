package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** `openapi/apps-v1.json` is the cluster's `/openapi/v3/apis/apps/v1`, trimmed to a few fields of a Deployment and one StatefulSet. */
class KindSchemasTest {

  private fun obj(json: String) = KubeClient.json.parseToJsonElement(json).jsonObject

  private val apps = OpenApiIndex.of(javaClass.getResource("/openapi/apps-v1.json")!!.readText())!!
  private val deployment = KindSchemas.fromOpenApi(apps, "apps", "v1", "Deployment")!!

  /** The entry at [path], unfolding the fields on the way as the Schema tab does. */
  private fun at(schema: KindSchema, path: String): SchemaEntry {
    var level = KindSchemas.fields(schema)
    var found: SchemaEntry? = null
    KindSchemas.locate(schema, path).forEach { p ->
      found = level.first { it.path == p }
      level = KindSchemas.children(schema, found!!)
    }
    return found!!.also { assertEquals(path, it.path) }
  }

  private val crd =
    obj(
      """
      {"apiVersion":"apiextensions.k8s.io/v1","kind":"CustomResourceDefinition","metadata":{"name":"widgets.example.com"},
       "spec":{"group":"example.com","names":{"kind":"Widget","plural":"widgets"},"scope":"Namespaced","versions":[
        {"name":"v1alpha1","served":true,"storage":false,"deprecated":true,"schema":{"openAPIV3Schema":{"type":"object","properties":{"spec":{"type":"object","x-kubernetes-preserve-unknown-fields":true}}}}},
        {"name":"v1","served":true,"storage":true,"schema":{"openAPIV3Schema":{"type":"object","properties":{
          "apiVersion":{"type":"string"},"kind":{"type":"string"},"metadata":{"type":"object"},
          "spec":{"type":"object","required":["size"],"properties":{
            "size":{"type":"integer","minimum":1,"maximum":10,"default":3,"description":"How many.\n\nMore words."},
            "mode":{"type":"string","enum":["Fast","Safe"],"pattern":"^[A-Z]","x-kubernetes-validations":[{"rule":"self == oldSelf","message":"mode is immutable"}]},
            "port":{"x-kubernetes-int-or-string":true,"anyOf":[{"type":"integer"},{"type":"string"}]},
            "parts":{"type":"array","x-kubernetes-list-type":"map","x-kubernetes-list-map-keys":["name","zone"],"minItems":1,"items":{"type":"object","required":["name"],"properties":{"name":{"type":"string","maxLength":63},"zone":{"type":"string"}}}},
            "tags":{"type":"array","x-kubernetes-list-type":"set","items":{"type":"string"}},
            "extra":{"type":"object","additionalProperties":{"type":"object","properties":{"value":{"type":"string"}}},"x-kubernetes-map-type":"atomic"},
            "template":{"type":"object","x-kubernetes-embedded-resource":true,"x-kubernetes-preserve-unknown-fields":true,"nullable":true},
            "odd":{"type":"string","x-kubernetes-future":"yes","exclusiveMinimum":true,"minimum":0}
          }},
          "status":{"type":"object","properties":{"ready":{"type":"boolean"}}}
        }}}},
        {"name":"v0","served":false,"storage":false}
       ]}}
      """.trimIndent(),
    )
  private val versions = KindSchemas.fromCrd(crd)
  private val widget = versions.first { it.name == "v1" }.schema!!

  @Test
  fun aBuiltInKindTakesTheSchemasItReachesAndNoOther() {
    assertEquals("Deployment enables declarative updates for Pods and ReplicaSets.", deployment.root["description"]!!.toString().trim('"'))
    assertTrue("io.k8s.api.core.v1.Container" in deployment.defs)
    assertTrue("io.k8s.apimachinery.pkg.api.resource.Quantity" in deployment.defs)
    assertFalse("io.k8s.api.apps.v1.StatefulSet" in deployment.defs)
    assertEquals(14, deployment.defs.size)
    assertNull(KindSchemas.fromOpenApi(apps, "apps", "v1", "DaemonSet"))
    assertNull(KindSchemas.fromOpenApi(apps, "apps", "v2", "Deployment"))
  }

  @Test
  fun theRootListsTheFieldsOfTheObject() {
    val root = KindSchemas.fields(deployment)
    assertEquals(listOf("apiVersion", "kind", "metadata", "spec", "status"), root.map { it.name })
    val byName = root.associateBy { it.name }
    assertEquals("ObjectMeta", byName.getValue("metadata").type)
    assertEquals("DeploymentSpec", byName.getValue("spec").type)
    assertEquals("string", byName.getValue("kind").type)
    assertTrue(byName.getValue("spec").opens)
    assertFalse(byName.getValue("kind").opens)
  }

  @Test
  fun aRefKeepsTheDescriptionOfTheFieldThatPointsToIt() {
    val template = at(deployment, "spec.template")
    assertEquals("PodTemplateSpec", template.type)
    assertTrue(template.description, template.description.startsWith("Template describes the pods that will be created."))
    // `default: {}` beside a ref says nothing.
    assertNull(template.default)
    assertTrue(at(deployment, "spec.selector").required)
  }

  @Test
  fun aDeepPathGoesThroughListsWithTheirSteps() {
    val containers = at(deployment, "spec.template.spec.containers")
    assertEquals("[]Container", containers.type)
    assertEquals(listOf("A list keyed by name: an apply merges its items by key."), containers.hints.map { it.en() })
    val image = at(deployment, "spec.template.spec.containers[].image")
    assertEquals("string", image.type)
    assertEquals(
      listOf("spec", "spec.template", "spec.template.spec", "spec.template.spec.containers", "spec.template.spec.containers[].image"),
      KindSchemas.locate(deployment, "spec.template.spec.containers.image"),
    )
    assertEquals(KindSchemas.locate(deployment, "spec.template.spec.containers.image"), KindSchemas.locate(deployment, "spec.template.spec.containers[].image"))
  }

  @Test
  fun builtInTypesReadAsKubectlExplainWritesThem() {
    assertEquals("map[string]string", at(deployment, "spec.template.spec.nodeSelector").type)
    assertEquals("map[string]Quantity", at(deployment, "spec.template.spec.containers[].resources.limits").type)
    assertEquals("integer", at(deployment, "spec.replicas").type)
    assertEquals("int32", at(deployment, "spec.replicas").format)
    val surge = at(deployment, "spec.strategy.rollingUpdate.maxSurge")
    assertEquals("IntOrString", surge.type)
    assertNull(surge.format)
    assertEquals(listOf("Takes an integer or a string."), surge.hints.map { it.en() })
    val ports = at(deployment, "spec.template.spec.containers[].ports")
    assertEquals(listOf("A list keyed by containerPort, protocol: an apply merges its items by key.", "A strategic merge patch merges its items by containerPort."), ports.hints.map { it.en() })
  }

  @Test
  fun aPathPastTheSchemaStopsWhereItGoes() {
    assertEquals(listOf("metadata", "metadata.labels"), KindSchemas.locate(deployment, "metadata.labels.app"))
    assertEquals(listOf("spec"), KindSchemas.locate(deployment, "spec.nothing.here"))
    assertEquals(emptyList<String>(), KindSchemas.locate(deployment, "nothing"))
    assertEquals(emptyList<String>(), KindSchemas.locate(deployment, ""))
  }

  @Test
  fun everyVersionOfADefinitionIsListedWithItsSchema() {
    assertEquals(listOf("v1alpha1", "v1", "v0"), versions.map { it.name })
    assertTrue(versions[0].deprecated)
    assertFalse(versions[2].served)
    assertNull(versions[2].schema)
    assertEquals("v1", KindSchemas.shownFirst(versions)?.name)
    assertEquals("v1alpha1", KindSchemas.shownFirst(versions.map { it.copy(storage = false) })?.name)
    val spec = KindSchemas.fields(versions[0].schema!!).single()
    assertEquals("Object", spec.type)
    assertFalse(spec.opens)
    assertEquals(listOf("Keeps fields the schema does not name."), spec.hints.map { it.en() })
  }

  @Test
  fun aFieldSaysItsValuesBoundsAndRules() {
    val size = at(widget, "spec.size")
    assertTrue(size.required)
    assertEquals("3", size.default)
    assertEquals(listOf(SchemaLimit(SchemaLimit.Kind.RANGE, "1..10")), size.limits)
    assertEquals("How many.\n\nMore words.", size.description)
    val mode = at(widget, "spec.mode")
    assertEquals(listOf("Fast", "Safe"), mode.values)
    assertEquals("^[A-Z]", mode.pattern)
    assertEquals(listOf(SchemaRule("self == oldSelf", "mode is immutable")), mode.rules)
    assertEquals(listOf(SchemaLimit(SchemaLimit.Kind.RANGE, "> 0")), at(widget, "spec.odd").limits)
  }

  @Test
  fun kubernetesExtensionsAreSaidInWords() {
    val port = at(widget, "spec.port")
    assertEquals("int-or-string", port.type)
    assertEquals(listOf("Takes an integer or a string."), port.hints.map { it.en() })
    val parts = at(widget, "spec.parts")
    assertEquals("[]Object", parts.type)
    assertEquals(listOf("A list keyed by name, zone: an apply merges its items by key."), parts.hints.map { it.en() })
    assertEquals(listOf(SchemaLimit(SchemaLimit.Kind.ITEMS, "≥ 1")), parts.limits)
    assertEquals(listOf("A list of unique values: an apply merges them."), at(widget, "spec.tags").hints.map { it.en() })
    assertEquals("[]string", at(widget, "spec.tags").type)
    assertEquals(listOf("Replaced whole by an apply."), at(widget, "spec.extra").hints.map { it.en() })
    assertEquals(
      listOf("May be null.", "Keeps fields the schema does not name.", "Holds a whole object, with its own apiVersion, kind and metadata."),
      at(widget, "spec.template").hints.map { it.en() },
    )
    assertEquals(listOf("x-kubernetes-future: yes"), at(widget, "spec.odd").hints.map { it.en() })
  }

  @Test
  fun listsAndMapsOfObjectsOpenOnTheFieldsOfAnItem() {
    val name = at(widget, "spec.parts[].name")
    assertTrue(name.required)
    assertEquals(listOf(SchemaLimit(SchemaLimit.Kind.LENGTH, "≤ 63")), name.limits)
    val extra = at(widget, "spec.extra")
    assertEquals("map[string]Object", extra.type)
    assertEquals(listOf("spec.extra.*.value"), KindSchemas.children(widget, extra).map { it.path })
    // A map's key in a path is any name; a path ending on a map's key stops at the map.
    assertEquals(listOf("spec", "spec.extra", "spec.extra.*.value"), KindSchemas.locate(widget, "spec.extra.mine.value"))
    assertEquals(listOf("spec", "spec.extra", "spec.extra.*.value"), KindSchemas.locate(widget, "spec.extra.*.value"))
    assertEquals(listOf("spec", "spec.extra", "spec.extra.*.value"), KindSchemas.locate(widget, "spec.extra.value"))
  }

  @Test
  fun theKeysOfAYamlLineLeadToTheirField() {
    assertEquals("spec.template.spec.containers[].image", KindSchemas.at(deployment, listOf("spec", "template", "spec", "containers", "image"))?.path)
    assertEquals("spec.replicas", KindSchemas.at(deployment, listOf("spec", "replicas"))?.path)
    // Keys under labels are names of their own: the line describes the labels.
    assertEquals("metadata.labels", KindSchemas.at(deployment, listOf("metadata", "labels", "app.kubernetes.io/name"))?.path)
    // The key after a map is its own name; the field under it is the map's item field.
    assertEquals("spec.extra.*.value", KindSchemas.at(widget, listOf("spec", "extra", "mine", "value"))?.path)
    assertEquals("spec.extra", KindSchemas.at(widget, listOf("spec", "extra", "mine"))?.path)
    assertNull(KindSchemas.at(deployment, listOf("spec", "nothing")))
    assertNull(KindSchemas.at(deployment, emptyList()))
  }

  @Test
  fun aSchemaOfSharedLoopsStaysFinite() {
    val loop =
      KindSchema(
        obj("""{"type":"object","properties":{"props":{"${'$'}ref":"#/components/schemas/x.Props"}}}"""),
        mapOf("x.Props" to obj("""{"type":"object","properties":{"not":{"${'$'}ref":"#/components/schemas/x.Props"},"self":{"${'$'}ref":"#/components/schemas/x.Self"}}}"""), "x.Self" to obj("""{"${'$'}ref":"#/components/schemas/x.Self"}""")),
      )
    val props = KindSchemas.fields(loop).single()
    assertEquals("Props", props.type)
    val not = KindSchemas.children(loop, props).first { it.name == "not" }
    assertEquals("props.not.not", KindSchemas.children(loop, not).first { it.name == "not" }.path)
    assertFalse(KindSchemas.children(loop, props).first { it.name == "self" }.opens)
  }
}
