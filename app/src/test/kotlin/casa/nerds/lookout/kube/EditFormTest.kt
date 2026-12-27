package casa.nerds.lookout.kube

import casa.nerds.lookout.kube.SchemaSkeleton.ValueType
import java.io.File
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Against the whole schema the demo cluster serves for a Deployment. */
class EditFormTest {
  private val type = ResourceTypes.forKind("Deployment")!!
  private val schema by lazy {
    val text = GZIPInputStream(File("src/main/assets/demo/schemas/openapi/apis__apps__v1.json.gz").inputStream()).bufferedReader().use { it.readText() }
    KindSchemas.fromOpenApi(OpenApiIndex.of(text)!!, "apps", "v1", "Deployment")!!
  }

  private val web =
    """{"apiVersion":"apps/v1","kind":"Deployment","metadata":{"name":"web","namespace":"shop","labels":{"app":"web","tier":"front"},
      "annotations":{"deployment.kubernetes.io/revision":"3","note":"kept"}},
      "spec":{"replicas":2,"paused":false,"selector":{"matchLabels":{"app":"web"}},"template":{"metadata":{"labels":{"app":"web"}},
      "spec":{"containers":[{"name":"web","image":"web:1","args":["--set=a,b","-v"],"command":["run","fast"],
        "env":[{"name":"A","value":"1"},{"name":"B","value":"2"},{"name":"C","valueFrom":{"fieldRef":{"fieldPath":"status.podIP"}}}],
        "resources":{"limits":{"memory":"256Mi"}}},{"name":"proxy","image":"proxy:1"}]}}}}"""
      .let { Json.parseToJsonElement(it).jsonObject }

  private val start by lazy { EditForm.of(type, schema, web)!! }

  private fun id(path: String) = start.all.first { it.id == path }.id

  private fun edited(vararg typed: Pair<String, String>, shown: List<CreateForm.Field> = start.all): JsonObject = EditForm.edited(start, shown, start.typed + typed)

  /** What changes, as the operations the edit sends. */
  private fun ops(to: JsonObject) = JsonPatch.body(JsonPatch.diff(web, to))

  private val containers = "spec.template.spec.containers"

  @Test
  fun theFormHoldsWhatTheObjectSets() {
    assertEquals("2", start.typed["spec.replicas"])
    assertEquals("false", start.typed["spec.paused"])
    assertEquals("web:1", start.typed["$containers.[0].image"])
    assertEquals("proxy:1", start.typed["$containers.[1].image"])
    assertEquals("status.podIP", start.typed["$containers.[0].env.[2].valueFrom.fieldRef.fieldPath"])
    // What Kubernetes writes itself is not offered, nor what names the object.
    assertTrue(start.typed.keys.none { it == "metadata.name" } && start.typed.values.none { "revision" in it })
  }

  @Test
  fun theRoleOfABindingIsSetOnce() {
    val text = GZIPInputStream(File("src/main/assets/demo/schemas/openapi/apis__rbac.authorization.k8s.io__v1.json.gz").inputStream()).bufferedReader().use { it.readText() }
    val group = "rbac.authorization.k8s.io"
    val binding = """{"metadata":{"name":"anna-edits"},"roleRef":{"apiGroup":"$group","kind":"Role","name":"edit"},"subjects":[{"apiGroup":"$group","kind":"User","name":"anna"}]}"""
    val form = EditForm.of(ResourceType("RoleBinding", group, "v1", "rolebindings", true), KindSchemas.fromOpenApi(OpenApiIndex.of(text)!!, group, "v1", "RoleBinding")!!, Json.parseToJsonElement(binding).jsonObject)!!
    assertEquals("anna", form.typed["subjects.[0].name"])
    assertTrue(form.typed.keys.none { it.startsWith("roleRef") })
    val to = EditForm.edited(form, form.all, form.typed + mapOf("subjects.[0].kind" to "ServiceAccount", "subjects.[0].name" to "ci"))
    assertEquals("its group is that of the kind before", Json.parseToJsonElement("""[{"kind":"ServiceAccount","name":"ci"}]"""), to["subjects"])
    val same = EditForm.edited(form, form.all, form.typed + ("subjects.[0].name" to "eva"))
    assertEquals(Json.parseToJsonElement("""[{"apiGroup":"$group","kind":"User","name":"eva"}]"""), same["subjects"])
  }

  @Test
  fun aClassShowsWhatCanChangeOfItAlone() {
    fun of(group: String, kind: String, body: String): Pair<EditForm.Start, FormDraft> {
      val text = GZIPInputStream(File("src/main/assets/demo/schemas/openapi/apis__${group}__v1.json.gz").inputStream()).bufferedReader().use { it.readText() }
      val obj = Json.parseToJsonElement("""{"apiVersion":"$group/v1","kind":"$kind","metadata":{"name":"fast"},$body}""").jsonObject
      val type = ResourceType(kind, group, "v1", kind.lowercase(), false)
      val schema = KindSchemas.fromOpenApi(OpenApiIndex.of(text)!!, group, "v1", kind)!!
      val form = EditForm.of(type, schema, obj)!!
      return form to FormDraft(type, schema, SchemaSkeleton.nodeOf(obj) as SchemaSkeleton.Node.Fields, form.all, form.added, form.once)
    }
    fun shown(group: String, kind: String, body: String) = of(group, kind, body).first.all.map { it.id }
    assertEquals(
      listOf("allowVolumeExpansion"),
      shown("storage.k8s.io", "StorageClass", """"provisioner":"csi.example.com","parameters":{"type":"ssd"},"reclaimPolicy":"Delete","volumeBindingMode":"WaitForFirstConsumer","allowVolumeExpansion":true"""),
    )
    assertEquals(listOf("description"), shown("scheduling.k8s.io", "PriorityClass", """"value":1000,"preemptionPolicy":"Never","description":"batch work""""))
    assertEquals(listOf("spec.parameters.kind", "spec.parameters.name"), shown("networking.k8s.io", "IngressClass", """"spec":{"controller":"example.com/web","parameters":{"kind":"Settings","name":"web"}}"""))
    val job = """"spec":{"backoffLimitPerIndex":1,"completionMode":"Indexed","podFailurePolicy":{"rules":[{"action":"Ignore","onPodConditions":[{"type":"DisruptionTarget","status":"True"}]}]},"ttlSecondsAfterFinished":60}"""
    assertEquals(listOf("spec.ttlSecondsAfterFinished"), shown("batch", "Job", job))
    // Nothing but what is set once: the form opens for what can be added, and offers none of it again.
    val (bare, draft) = of("storage.k8s.io", "StorageClass", """"provisioner":"csi.example.com","parameters":{"type":"ssd"},"reclaimPolicy":"Delete","volumeBindingMode":"Immediate"""")
    assertEquals(emptyList<String>(), bare.all.map { it.id })
    assertEquals(setOf("parameters", "provisioner", "reclaimPolicy", "volumeBindingMode"), bare.once)
    val offered = FormFields.search(draft.schema, "", once = bare.once, limit = 500).map { it.path }
    assertTrue("allowVolumeExpansion" in offered && offered.none { it in bare.once })
    assertTrue(FormFields.shortcuts(draft).map { it.label }.let { "allowVolumeExpansion" in it && "parameters" !in it })
  }

  @Test
  fun aDefaultIsLeftOutAndCanBeSet() {
    val more = Json.parseToJsonElement(web.toString().replace("\"paused\":false", "\"paused\":false,\"revisionHistoryLimit\":10,\"progressDeadlineSeconds\":30")).jsonObject
    val form = EditForm.of(type, schema, more)!!
    assertNull(form.typed["spec.revisionHistoryLimit"])
    assertEquals("30", form.typed["spec.progressDeadlineSeconds"])
    val limit = CreateForm.Field(listOf("spec", "revisionHistoryLimit"), "revisionHistoryLimit", ValueType.INTEGER)
    val to = EditForm.edited(form, form.all + limit, form.typed + (limit.id to "3"))
    assertEquals("3", to.getValue("spec").jsonObject["revisionHistoryLimit"].toString())
    assertEquals(1, JsonPatch.diff(more, to).size)
  }

  private fun core(kind: String, spec: String): EditForm.Start {
    val text = GZIPInputStream(File("src/main/assets/demo/schemas/openapi/api__v1.json.gz").inputStream()).bufferedReader().use { it.readText() }
    val obj = Json.parseToJsonElement("""{"apiVersion":"v1","kind":"$kind","metadata":{"name":"web","namespace":"shop"},"spec":$spec}""").jsonObject
    return EditForm.of(ResourceTypes.forKind(kind)!!, KindSchemas.fromOpenApi(OpenApiIndex.of(text)!!, "", "v1", kind)!!, obj)!!
  }

  @Test
  fun aServiceShowsWhatCanChangeOfIt() {
    val spec =
      """{"clusterIP":"10.100.2.140","clusterIPs":["10.100.2.140"],"internalTrafficPolicy":"Cluster","ipFamilies":["IPv4"],"ipFamilyPolicy":"SingleStack",
        "ports":[{"name":"main","port":8096,"protocol":"TCP","targetPort":8096}],"selector":{"app":"web"},"sessionAffinity":"None","type":"ClusterIP"}"""
    val form = core("Service", spec)
    assertEquals(listOf("spec.ipFamilies", "spec.type"), form.fields.map { it.id })
    assertEquals(listOf("ports", "selector"), form.added.mapNotNull { it.group?.title }.distinct())
    assertEquals("ClientIP", core("Service", spec.replace("None", "ClientIP")).typed["spec.sessionAffinity"])
  }

  @Test
  fun aClaimShowsItsSizeAlone() {
    val form = core("PersistentVolumeClaim", """{"accessModes":["ReadWriteOnce"],"resources":{"requests":{"storage":"20Gi"}},"storageClassName":"fast","volumeMode":"Filesystem","volumeName":"pvc-1"}""")
    assertEquals(listOf("storage", "20Gi"), form.typed.values.toList())
  }

  @Test
  fun anItemStartsWithItsNameAndLabelsComeLast() {
    assertEquals(listOf("name", "image"), start.added.filter { it.group?.id == "$containers.[0]" }.map { it.label }.take(2))
    val titles = start.added.mapNotNull { it.group?.title }.distinct()
    assertTrue(titles.toString(), titles.indexOf("containers") < titles.indexOfFirst { it.endsWith("labels") })
  }

  @Test
  fun sectionsOfOneNameAreToldApart() {
    val titles = start.added.mapNotNull { it.group }.associate { it.id to it.title }
    assertEquals("containers", titles["$containers.[0]"])
    assertEquals("env · web", titles["$containers.[0].env.[1]"])
    assertTrue(titles.getValue("metadata.labels.{0}") != titles.getValue("spec.template.metadata.labels.{0}"))
    assertEquals("annotations", titles["metadata.annotations.{1}"])
    // The selector of a Deployment is set once.
    assertTrue(start.typed.keys.none { "selector" in it })
    assertTrue("containers" !in start.folded && "annotations" in start.folded)
  }

  @Test
  fun aFormNobodyTouchedChangesNothing() {
    assertEquals(web, edited())
  }

  @Test
  fun onlyTheFieldTypedInChanges() {
    val to = edited(id("$containers.[0].image") to "web:2")
    assertEquals(1, JsonPatch.diff(web, to).size)
    assertTrue(ops(to), "web:2" in ops(to))
    val fewer = edited(id("spec.replicas") to "")
    assertNull(fewer.getValue("spec").jsonObject["replicas"])
    assertEquals(web.getValue("spec").jsonObject - "replicas", fewer.getValue("spec").jsonObject.toMap())
  }

  @Test
  fun aListWhoseTextsHoldACommaIsNotCutAtIt() {
    val fields = start.all.associateBy { it.id }
    assertEquals(ValueType.YAML, fields.getValue("$containers.[0].args").type)
    assertEquals(ValueType.LIST, fields.getValue("$containers.[0].command").type)
    val args = start.typed.getValue("$containers.[0].args")
    val to = edited("$containers.[0].args" to "$args\n- --more")
    assertTrue(to.toString(), "[\"--set=a,b\",\"-v\",\"--more\"]" in to.toString())
  }

  @Test
  fun itemsAreRemovedAndAddedInTheirPlace() {
    val env = "$containers.[0].env"
    val group = CreateForm.Group("$env.[3]", "env")
    val new = listOf("name", "value").map { CreateForm.Field("$env.[3].$it".split('.').fold(emptyList()) { all, s -> all + s }, it, ValueType.TEXT, group = group) }
    val shown = start.all.filter { it.group?.id != "$env.[0]" } + new
    val to = edited("$env.[1].value" to "3", "$env.[3].name" to "D", "$env.[3].value" to "4", shown = shown).toString()
    assertTrue(to, """"env":[{"name":"B","value":"3"},{"name":"C","valueFrom":{"fieldRef":{"fieldPath":"status.podIP"}}},{"name":"D","value":"4"}]""" in to)
  }

  @Test
  fun aContainerTakenOutGoesWithAllItHolds() {
    val to = edited(shown = start.all.filter { it.group?.id != "$containers.[0]" }).toString()
    assertTrue(to, """"containers":[{"name":"proxy","image":"proxy:1"}]""" in to)
  }

  @Test
  fun keysOfAMapAreRenamedTogether() {
    val to = edited("metadata.labels.{0}.{key}" to "tier", "metadata.labels.{1}.{key}" to "app")
    assertEquals("""{"tier":"web","app":"front"}""", to.getValue("metadata").jsonObject.getValue("labels").toString())
    val one = edited(shown = start.all.filter { it.group?.id != "metadata.labels.{1}" })
    assertEquals("""{"app":"web"}""", one.getValue("metadata").jsonObject.getValue("labels").toString())
    assertEquals(web.getValue("metadata").jsonObject["annotations"], one.getValue("metadata").jsonObject["annotations"])
  }

  @Test
  fun aTextThatIsNoValueOfItsFieldIsKeptForTheYaml() {
    val served = Json.parseToJsonElement(web.toString().replace("\"image\":\"proxy:1\"", "\"image\":\"proxy:1\",\"ports\":[{\"containerPort\":80}]")).jsonObject
    val form = EditForm.of(type, schema, served)!!
    val port = form.all.first { it.id == "$containers.[1].ports.[0].containerPort" }
    assertEquals("80", form.typed[port.id])
    for (text in listOf("", "1.5", "http")) {
      assertTrue(text, CreateForm.problem(port, text) != null)
      val to = EditForm.edited(form, form.all, form.typed + (port.id to text)).toString()
      assertTrue(to, "\"containerPort\":\"$text\"" in to)
    }
    assertEquals(""""x: [1"""", CreateForm.value(CreateForm.Field(listOf("spec", "free"), "free", ValueType.YAML), "x: [1").toString())
  }

  @Test
  fun aNumberOfAMapIsNeverEmpty() {
    fun entry(type: ValueType) = CreateForm.Field(listOf("spec", "weights", "{0}"), "value", type, optional = true)
    assertEquals(CreateForm.Problem.EMPTY, CreateForm.problem(entry(ValueType.INTEGER), ""))
    assertEquals(CreateForm.Problem.EMPTY, CreateForm.problem(entry(ValueType.NUMBER), " "))
    assertNull(CreateForm.problem(entry(ValueType.TEXT), ""))
  }

  @Test
  fun keysTakenOutLoseNoValue() {
    val to = edited("metadata.labels.{0}.{key}" to "", "metadata.labels.{1}.{key}" to " ")
    assertEquals("""{"<key>":"web","<key 2>":"front"}""", to.getValue("metadata").jsonObject.getValue("labels").toString())
  }

  @Test
  fun aVolumeIsNamedAndGoesToTheContainerThatIsLeft() {
    val shown = start.all.filterNot { it.id.startsWith("$containers.[0].") }
    fun tap(label: String, over: List<CreateForm.Field>) = FormDraft(type, schema, SchemaSkeleton.nodeOf(web) as SchemaSkeleton.Node.Fields, over).let { d -> FormFields.shortcuts(d).first { it.label == label }.add(d) }
    val config = tap("volume configMap", shown)
    val secret = tap("volume secret", shown + config)
    val env = tap("env", shown + config + secret)
    val typed = arrayOf(config[0].id to "web", config[1].id to "/etc/web", secret[0].id to "web", secret[1].id to "/etc/tls", env[0].id to "A")
    val to = edited(*typed, shown = shown + config + secret + env).toString()
    assertTrue(to, """"volumes":[{"configMap":{"name":"web"},"name":"web"},{"secret":{"secretName":"web"},"name":"web-2"}]""" in to)
    assertTrue(to, """"containers":[{"name":"proxy","image":"proxy:1","volumeMounts":[{"name":"web","mountPath":"/etc/web"},{"name":"web-2","mountPath":"/etc/tls"}],"env":[{"name":"A"}]}]""" in to)
  }

  @Test
  fun aFieldAddedAfterTheOnlyItemWasTakenOutIsOfANewOne() {
    val pulls = "spec.template.spec.imagePullSecrets"
    val private = Json.parseToJsonElement(web.toString().replace("\"containers\":", "\"imagePullSecrets\":[{\"name\":\"old\"}],\"containers\":")).jsonObject
    val form = EditForm.of(type, schema, private)!!
    val shown = form.all.filterNot { it.id.startsWith("$pulls.[0]") }
    val draft = FormDraft(type, schema, SchemaSkeleton.nodeOf(private) as SchemaSkeleton.Node.Fields, shown, form.added)
    val name = FormFields.add(draft, FormFields.search(schema, "imagePullSecrets name", limit = 500).first { it.path == "$pulls[].name" })
    assertEquals(listOf("$pulls.[1].name"), name.map { it.id })
    val to = EditForm.edited(form, shown + name, form.typed + (name.single().id to "new")).toString()
    assertTrue(to, "\"imagePullSecrets\":[{\"name\":\"new\"}]" in to)
  }

  @Test
  fun aListThatHoldsACredentialIsLeftOutAndTakesMore() {
    val private = Json.parseToJsonElement(web.toString().replace("[\"--set=a,b\",\"-v\"]", "[\"--password\",\"made-up-1\",\"-v\"]")).jsonObject
    val form = EditForm.of(type, schema, private)!!
    assertTrue(form.typed.toString(), form.typed.none { (id, text) -> id.startsWith("$containers.[0].args") || "made-up" in text })
    val draft = FormDraft(type, schema, SchemaSkeleton.nodeOf(private) as SchemaSkeleton.Node.Fields, form.all, form.added)
    val arg = FormFields.shortcuts(draft).first { it.label == "args" }.add(draft).single()
    val to = EditForm.edited(form, form.all + arg, form.typed + (arg.id to "--fast")).toString()
    assertTrue(to, """"args":["--password","made-up-1","-v","--fast"]""" in to)
  }

  private fun parts(vararg paths: String) =
    EditForm.parts(paths.map { CreateForm.Field(it.split('.'), it.substringAfterLast('.'), ValueType.TEXT) }).map { p -> p.under to p.fields.map { it.label } }

  @Test
  fun eachFieldStandsUnderTheObjectThatHoldsIt() {
    assertEquals(
      listOf(
        null to listOf("project"),
        "source" to listOf("repoURL", "path", "plugin.name"),
        "destination" to listOf("namespace", "server"),
        "syncPolicy" to listOf("retry.limit", "syncOptions"),
        "syncPolicy.automated" to listOf("prune", "selfHeal"),
        "syncPolicy.retry.backoff" to listOf("duration", "factor"),
      ),
      parts(
        "spec.source.repoURL", "spec.source.path", "spec.source.plugin.name", "spec.destination.namespace", "spec.destination.server", "spec.project",
        "spec.syncPolicy.automated.prune", "spec.syncPolicy.automated.selfHeal", "spec.syncPolicy.retry.backoff.duration", "spec.syncPolicy.retry.backoff.factor",
        "spec.syncPolicy.retry.limit", "spec.syncPolicy.syncOptions",
      ),
    )
  }

  @Test
  fun aFieldAloneHasItsWholePath() {
    assertEquals(listOf(null to listOf("replicas", "strategy.type", "template.spec.restartPolicy")), parts("spec.replicas", "spec.strategy.type", "spec.template.spec.restartPolicy"))
    assertEquals(listOf(null to listOf("rules[0].host", "immutable")), parts("spec.rules.[0].host", "immutable"))
    assertEquals(emptyList<Any>(), parts())
  }
}
