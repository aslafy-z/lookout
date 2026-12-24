package casa.nerds.lookout.kube

import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.en
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ObjectEditsTest {

  private fun obj(json: String) = KubeClient.json.decodeFromString(JsonObject.serializer(), json)

  private val deployment =
    obj(
      """
      {"apiVersion":"apps/v1","kind":"Deployment",
       "metadata":{"name":"shop","namespace":"web","resourceVersion":"41",
         "labels":{"app":"shop","app.kubernetes.io/name":"shop"},
         "annotations":{"team":"web","deployment.kubernetes.io/revision":"3"}},
       "spec":{"template":{"spec":{
         "initContainers":[{"name":"migrate","image":"shop-migrate:1.4"}],
         "containers":[
           {"name":"web","image":"nginx:1.27",
            "env":[{"name":"MODE","value":"prod"},{"name":"EMPTY"},
                   {"name":"TOKEN","valueFrom":{"secretKeyRef":{"name":"shop-token","key":"token"}}},
                   {"name":"NODE","valueFrom":{"fieldRef":{"fieldPath":"spec.nodeName"}}}],
            "resources":{"requests":{"cpu":"100m","memory":"64Mi"},"limits":{"memory":"128Mi"}}},
           {"name":"sidecar","image":"envoy:1.31"}]}}}}
      """
    )

  @Test
  fun eachKindTakesTheEditsThatApplyToIt() {
    val meta = listOf(ObjectEdits.Kind.LABEL, ObjectEdits.Kind.ANNOTATION)
    val template = listOf(ObjectEdits.Kind.IMAGE, ObjectEdits.Kind.ENV, ObjectEdits.Kind.RESOURCES)
    assertEquals(template + ObjectEdits.Kind.FIELD + meta, ObjectEdits.kinds("apps", "Deployment"))
    assertEquals(template + ObjectEdits.Kind.FIELD + meta, ObjectEdits.kinds("apps", "StatefulSet"))
    assertEquals(template + ObjectEdits.Kind.FIELD + meta, ObjectEdits.kinds("apps", "DaemonSet"))
    assertEquals(listOf(ObjectEdits.Kind.DATA) + meta, ObjectEdits.kinds("", "ConfigMap"))
    assertEquals(listOf(ObjectEdits.Kind.DATA) + meta, ObjectEdits.kinds("", "Secret"))
    assertEquals(meta, ObjectEdits.kinds("", "Node"))
    assertEquals(meta, ObjectEdits.kinds("", "Pod"))
    assertEquals(listOf(ObjectEdits.Kind.RESOURCES) + meta, ObjectEdits.kinds("", "Pod", resizes = true))
    assertEquals(listOf(ObjectEdits.Kind.FIELD) + meta, ObjectEdits.kinds("batch", "CronJob"))
    assertEquals(listOf(ObjectEdits.Kind.FIELD) + meta, ObjectEdits.kinds("example.com", "Deployment"))
    assertEquals(listOf(ObjectEdits.Kind.FIELD) + meta, ObjectEdits.kinds("external-secrets.io", "Secret"))
  }

  private val configMap =
    obj("""{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"site","namespace":"web","resourceVersion":"41","uid":"u"},"data":{"greeting":"hello","nginx.conf":"server {\n  listen 80;\n}\n"},"binaryData":{"logo":"iVBORw=="}}""")

  // user: "admin", pass: "s3cr3t\n", blob: the bytes ff fe 00.
  private val secret =
    obj("""{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db","namespace":"web","resourceVersion":"41"},"type":"Opaque","data":{"user":"YWRtaW4=","pass":"czNjcjN0Cg==","blob":"//4A"}}""")

  private fun refusal(o: JsonObject, edit: ObjectEdit) = ObjectEdits.refusal(o, edit)?.en()

  @Test
  fun aKeyOfAConfigMapIsSetAddedOrRemovedAlone() {
    assertEquals(mapOf("greeting" to "hello", "nginx.conf" to "server {\n  listen 80;\n}\n"), ObjectEdits.data(configMap))
    val set = ObjectEdits.patch(configMap, ObjectEdit.Data("nginx.conf", "server {\n  listen 8080;\n}\n"), "41")
    assertTrue(set.json)
    assertEquals(
      "[\n" +
        """  {"op":"test","path":"/metadata/resourceVersion","value":"41"},""" + "\n" +
        """  {"op":"replace","path":"/data/nginx.conf","value":"server {\n  listen 8080;\n}\n"}""" + "\n]",
      set.body,
    )
    assertEquals(set.body, set.shown)
    assertTrue(ObjectEdits.patch(configMap, ObjectEdit.Data("motd", "two\nlines"), "41").body.contains("""{"op":"add","path":"/data/motd","value":"two\nlines"}"""))
    assertTrue(ObjectEdits.patch(configMap, ObjectEdit.Data("greeting", null), "41").body.contains("""{"op":"remove","path":"/data/greeting"}"""))
    // A ConfigMap without data yet gets the map with its one key.
    val empty = JsonObject(configMap - "data")
    assertTrue(ObjectEdits.patch(empty, ObjectEdit.Data("a", "1"), "41").body.contains("""{"op":"add","path":"/data","value":{"a":"1"}}"""))
  }

  @Test
  fun aDataEditThatCannotBeMadeSaysWhy() {
    assertEquals("Type the key.", refusal(configMap, ObjectEdit.Data(" ", "x")))
    assertEquals("a/b is not a valid key: at most 253 letters, digits, - _ or .", refusal(configMap, ObjectEdit.Data("a/b", "x")))
    assertEquals("greeting already has this value.", refusal(configMap, ObjectEdit.Data("greeting", "hello")))
    assertEquals("This object has no key nope to remove.", refusal(configMap, ObjectEdit.Data("nope", null)))
    assertEquals("logo holds binary data. Lookout edits text only.", refusal(configMap, ObjectEdit.Data("logo", "x")))
    assertEquals("blob holds binary data. Lookout edits text only.", refusal(secret, ObjectEdit.Data("blob", "x")))
    assertNull(refusal(secret, ObjectEdit.Data("blob", null)))
    assertNull(refusal(configMap, ObjectEdit.Data("greeting", "")))
    val frozen = JsonObject(configMap + ("immutable" to kotlinx.serialization.json.JsonPrimitive(true)))
    assertTrue(refusal(frozen, ObjectEdit.Data("greeting", "hi"))!!.startsWith("This object is immutable"))
  }

  @Test
  fun aValueTooLongForAFieldIsToldAndCanBeReplacedWhole() {
    // A Helm release: base64 of gzip, hundreds of kilobytes on one line, base64 again in the Secret.
    val release = java.util.Base64.getEncoder().encodeToString(java.io.ByteArrayOutputStream().also { out -> java.util.zip.GZIPOutputStream(out).use { it.write("x".repeat(20_000).toByteArray()) } }.toByteArray()) + "A".repeat(9_000)
    val helm = obj("""{"apiVersion":"v1","kind":"Secret","metadata":{"name":"sh.helm.release.v1.cilium.v2","namespace":"kube-system","resourceVersion":"7","annotations":{"note":"${"n".repeat(9_000)}"}},"type":"helm.sh/release.v1","data":{"release":"${ObjectEdits.encoded(release)}"}}""")
    assertTrue(ObjectEdits.tooLong(ObjectEdits.data(helm).getValue("release")!!))
    // Cleared in the sheet, it is replaced whole, or removed.
    assertNull(refusal(helm, ObjectEdit.Data("release", "x")))
    assertNull(refusal(helm, ObjectEdit.Data("release", null)))
    assertNull(refusal(helm, ObjectEdit.Meta(annotation = true, key = "note", value = "short")))
    assertTrue(ObjectEdits.tooLongForYaml(helm))
    assertFalse(ObjectEdits.tooLongForYaml(configMap))
  }

  @Test
  fun aSecretValueGoesThroughBase64BothWays() {
    assertEquals(mapOf("user" to "admin", "pass" to "s3cr3t\n", "blob" to null), ObjectEdits.data(secret))
    for (text in listOf("", "plain", "two\nlines\n", "tab\tand spaces  ", "accents: é ü ñ", "emoji \uD83D\uDD11 key", "{\"json\": true}")) {
      assertEquals(text, ObjectEdits.decoded(ObjectEdits.encoded(text)))
    }
    assertEquals("cMOkc3M=", ObjectEdits.encoded("päss"))
    assertNull(ObjectEdits.decoded("//4A"))
    assertNull(ObjectEdits.decoded("not base64!"))
    assertEquals("pass already has this value.", refusal(secret, ObjectEdit.Data("pass", "s3cr3t\n")))
  }

  @Test
  fun aSecretEditSendsBase64AndShowsNoValue() {
    val patch = ObjectEdits.patch(secret, ObjectEdit.Data("pass", "päss"), "41")
    assertTrue(patch.body.contains("""{"op":"replace","path":"/data/pass","value":"cMOkc3M="}"""))
    assertEquals(
      "[\n" + """  {"op":"test","path":"/metadata/resourceVersion","value":"41"},""" + "\n" + """  {"op":"replace","path":"/data/pass","value":"••••••••"}""" + "\n]",
      patch.shown,
    )
    val added = ObjectEdits.patch(secret, ObjectEdit.Data("token", "abc"), "41")
    assertTrue(added.body.contains("""{"op":"add","path":"/data/token","value":"YWJj"}"""))
    assertFalse(added.shown.contains("YWJj"))
    assertFalse(ObjectEdit.Data("pass", "päss").toString().contains("päss"))
    assertFalse(WriteAction.Edit("/p", "web", "db", "41", ObjectEdit.Data("pass", "päss")).toString().contains("päss"))
  }

  @Test
  fun theDiffOfASecretSaysWhichValuesChangeAndShowsNone() {
    val after = obj("""{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db","namespace":"web","resourceVersion":"42"},"type":"Opaque","data":{"user":"YWRtaW4=","pass":"cMOkc3M=","token":"YWJj"}}""")
    val changed = ObjectEdits.diff(secret, after).filter { it.mark == DiffMark.ADDED || it.mark == DiffMark.REMOVED }
    assertEquals(
      listOf(
        DiffLine(DiffMark.REMOVED, "  pass: \"<hidden>\""),
        DiffLine(DiffMark.REMOVED, "  blob: \"<hidden>\""),
        DiffLine(DiffMark.ADDED, "  pass: \"<hidden, new value>\""),
        DiffLine(DiffMark.ADDED, "  token: \"<hidden, new value>\""),
      ),
      changed,
    )
  }

  @Test
  fun theDiffOfASecretSaysWhenAValueIsEmptied() {
    val after = obj("""{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db","namespace":"web","resourceVersion":"42"},"type":"Opaque","data":{"user":"YWRtaW4=","pass":"","blob":""}}""")
    assertTrue(ObjectEdits.diff(secret, after).contains(DiffLine(DiffMark.ADDED, "  pass: \"<empty>\"")))
  }

  @Test
  fun theLastAppliedCopyOfASecretIsNeverShown() {
    val applied = obj(
      """{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db","resourceVersion":"41","annotations":{"note":"kept","kubectl.kubernetes.io/last-applied-configuration":"{\"stringData\":{\"pass\":\"s3cr3t\"}}"}},"data":{"pass":"czNjcjN0"}}"""
    )
    assertEquals(mapOf("note" to "kept"), ObjectEdits.annotations(applied))
    val after = JsonObject(applied + ("data" to obj("""{"pass":"cMOkc3M="}""")))
    assertFalse(ObjectEdits.diff(applied, after).any { "s3cr3t" in it.text })
    assertFalse("s3cr3t" in YamlView.render(applied))
    assertTrue("note: kept" in YamlView.render(applied))
  }

  private val widget = obj("""{"apiVersion":"example.com/v1","kind":"Widget","metadata":{"name":"w","resourceVersion":"41"},"spec":{"suspend":false,"replicas":2,"mode":"fast","interval":"5m","nested":{"a":1}}}""")
  private val suspend = SchemaField("suspend", SchemaField.Type.BOOLEAN)
  private val replicas = SchemaField("replicas", SchemaField.Type.INTEGER, minimum = 1, maximum = 9, required = true)
  private val mode = SchemaField("mode", SchemaField.Type.CHOICE, choices = listOf("fast", "safe"))
  private val interval = SchemaField("interval", SchemaField.Type.TEXT, pattern = "^([0-9]+(\\.[0-9]+)?(ms|s|m|h))+$")
  private val note = SchemaField("note", SchemaField.Type.TEXT)

  private fun op(edit: ObjectEdit) = ObjectEdits.patch(widget, edit, "41").body.lines()[2].trim()

  @Test
  fun aSpecFieldIsSentWithTheTypeItsSchemaGives() {
    assertEquals("""{"op":"replace","path":"/spec/suspend","value":true}""", op(ObjectEdit.Field(suspend, "true")))
    assertEquals("""{"op":"replace","path":"/spec/replicas","value":3}""", op(ObjectEdit.Field(replicas, " 3 ")))
    assertEquals("""{"op":"replace","path":"/spec/mode","value":"safe"}""", op(ObjectEdit.Field(mode, "safe")))
    assertEquals("""{"op":"replace","path":"/spec/interval","value":"1h30m"}""", op(ObjectEdit.Field(interval, "1h30m")))
    assertEquals("""{"op":"add","path":"/spec/note","value":"42"}""", op(ObjectEdit.Field(note, "42")))
    assertEquals("""{"op":"remove","path":"/spec/mode"}""", op(ObjectEdit.Field(mode, null)))
    assertEquals(4, ObjectEdits.patch(widget, ObjectEdit.Field(mode, "safe"), "41").body.lines().size)
  }

  @Test
  fun aSpecFieldEditThatCannotBeMadeSaysWhy() {
    assertEquals("suspend already has this value.", refusal(widget, ObjectEdit.Field(suspend, "false")))
    assertEquals("replicas already has this value.", refusal(widget, ObjectEdit.Field(replicas, "2")))
    assertEquals("Type a whole number.", refusal(widget, ObjectEdit.Field(replicas, "two")))
    assertEquals("Type a whole number.", refusal(widget, ObjectEdit.Field(replicas, "")))
    assertEquals("replicas is at least 1.", refusal(widget, ObjectEdit.Field(replicas, "0")))
    assertEquals("replicas is at most 9.", refusal(widget, ObjectEdit.Field(replicas, "10")))
    assertEquals("The schema requires replicas: it cannot be removed.", refusal(widget, ObjectEdit.Field(replicas, null)))
    assertEquals("Pick one of the values the schema allows for mode.", refusal(widget, ObjectEdit.Field(mode, "slow")))
    assertEquals("interval must match ^([0-9]+(\\.[0-9]+)?(ms|s|m|h))+$, as the schema says.", refusal(widget, ObjectEdit.Field(interval, "soon")))
    assertEquals("Type a value, or remove the field.", refusal(widget, ObjectEdit.Field(note, "")))
    assertEquals("note is not set: there is nothing to remove.", refusal(widget, ObjectEdit.Field(note, null)))
    assertNull(refusal(widget, ObjectEdit.Field(interval, "90s")))
  }

  @Test
  fun readsTheContainersToPrefillFrom() {
    val containers = ObjectEdits.containers(deployment)
    assertEquals(listOf("web", "sidecar", "migrate"), containers.map { it.name })
    val web = containers.first()
    assertEquals("nginx:1.27", web.image)
    assertEquals(ObjectEdits.EnvVar("MODE", "prod", null), web.env[0])
    assertEquals(ObjectEdits.EnvVar("EMPTY", "", null), web.env[1])
    assertEquals(ObjectEdits.EnvVar("TOKEN", null, raw("the Secret shop-token")), web.env[2].let { it.copy(source = it.source?.en()?.let(::raw)) })
    assertEquals(ObjectEdits.EnvVar("NODE", null, raw("the pod's field spec.nodeName")), web.env[3].let { it.copy(source = it.source?.en()?.let(::raw)) })
    assertEquals(mapOf("requests.cpu" to "100m", "requests.memory" to "64Mi", "limits.memory" to "128Mi"), web.resources)
  }

  @Test
  fun imageIsAStrategicMergeOfOneContainerHeldToTheVersionRead() {
    val patch = ObjectEdits.patch(deployment, ObjectEdit.Image("web", "nginx:1.28"), "41")
    assertTrue(patch.strategic)
    assertEquals("""{"metadata":{"resourceVersion":"41"},"spec":{"template":{"spec":{"containers":[{"name":"web","image":"nginx:1.28"}]}}}}""", patch.body)
  }

  private fun pod(qos: String, phase: String = "Running", annotations: String = "", spec: String = "", web: String = """"resources":{"requests":{"memory":"128Mi"}},""") =
    obj(
      """
      {"apiVersion":"v1","kind":"Pod","metadata":{"name":"shop-1","namespace":"web","resourceVersion":"41","annotations":{$annotations}},
       "spec":{$spec
         "initContainers":[{"name":"migrate","image":"shop-migrate:1.4"},{"name":"proxy","image":"envoy:1.31","restartPolicy":"Always"}],
         "containers":[{"name":"web","image":"nginx:1.27","resources":{"requests":{"memory":"128Mi"},"limits":{"memory":"128Mi"}}}]},
       "status":{"phase":"$phase","qosClass":"$qos","containerStatuses":[{"name":"web",$web"state":{"running":{"startedAt":"2026-12-24T10:00:00Z"}}}]}}
      """
    )

  @Test
  fun aRunningPodTakesOtherRequestsAndLimits() {
    val more = ObjectEdit.Resources("web", "memory", limit = true, "256Mi")
    val running = pod("Burstable")
    assertEquals("a container that ran before the others is over", listOf("web", "proxy"), ObjectEdits.containers(running).map { it.name })
    assertEquals("""{"metadata":{"resourceVersion":"41"},"spec":{"containers":[{"name":"web","resources":{"limits":{"memory":"256Mi"}}}]}}""", ObjectEdits.patch(running, more, "41").body)
    assertEquals("""{"metadata":{"resourceVersion":"41"},"spec":{"containers":[{"name":"web","resources":{"requests":{"memory":"256Mi"},"limits":{"memory":"256Mi"}}}]}}""", ObjectEdits.patch(pod("Guaranteed"), more, "41").body)
    assertEquals("A running pod keeps its requests and limits. Give another value.", refusal(running, more.copy(quantity = null)))
    assertNull(ObjectEdits.resizeBlocked(running))
    assertEquals("This pod has none, and takes none as it runs", ObjectEdits.resizeBlocked(pod("BestEffort"))?.en())
    assertEquals("The pod has ended", ObjectEdits.resizeBlocked(pod("Burstable", phase = "Failed"))?.en())
    assertEquals("A static pod: the file on its machine sets them", ObjectEdits.resizeBlocked(pod("Burstable", annotations = """"kubernetes.io/config.mirror":"a""""))?.en())
    assertEquals("A Windows pod takes no others as it runs", ObjectEdits.resizeBlocked(pod("Burstable", spec = """"os":{"name":"windows"},"""))?.en())
    assertEquals("a kubelet that does not say what the container has", "Its machine cannot change them as it runs", ObjectEdits.resizeBlocked(pod("Burstable", web = ""))?.en())
    assertNull(ObjectEdits.resizeBlocked(deployment))
  }

  @Test
  fun anInitContainerIsPatchedInItsOwnList() {
    val patch = ObjectEdits.patch(deployment, ObjectEdit.Image("migrate", "shop-migrate:1.5"), "41")
    assertEquals("""{"metadata":{"resourceVersion":"41"},"spec":{"template":{"spec":{"initContainers":[{"name":"migrate","image":"shop-migrate:1.5"}]}}}}""", patch.body)
  }

  @Test
  fun imageIsRefusedWhenItChangesNothingOrCannotBeOne() {
    assertEquals("web already runs this image.", ObjectEdits.refusal(deployment, ObjectEdit.Image("web", "nginx:1.27"))?.en())
    assertEquals("Type the image to run.", ObjectEdits.refusal(deployment, ObjectEdit.Image("web", ""))?.en())
    assertEquals("An image reference has no space in it.", ObjectEdits.refusal(deployment, ObjectEdit.Image("web", "nginx 1.28"))?.en())
    assertEquals("This object has no container gone any more.", ObjectEdits.refusal(deployment, ObjectEdit.Image("gone", "nginx:1.28"))?.en())
  }

  @Test
  fun envSetsAddsAndRemovesOneVariableByName() {
    val set = ObjectEdits.patch(deployment, ObjectEdit.Env("web", "MODE", "staging"), "41")
    assertTrue(set.strategic)
    assertEquals("""{"metadata":{"resourceVersion":"41"},"spec":{"template":{"spec":{"containers":[{"name":"web","env":[{"name":"MODE","value":"staging"}]}]}}}}""", set.body)
    val add = ObjectEdits.patch(deployment, ObjectEdit.Env("sidecar", "LOG", "say \"hi\""), "41")
    assertEquals("""{"metadata":{"resourceVersion":"41"},"spec":{"template":{"spec":{"containers":[{"name":"sidecar","env":[{"name":"LOG","value":"say \"hi\""}]}]}}}}""", add.body)
    val remove = ObjectEdits.patch(deployment, ObjectEdit.Env("web", "MODE", null), "41")
    assertEquals("""{"metadata":{"resourceVersion":"41"},"spec":{"template":{"spec":{"containers":[{"name":"web","env":[{"name":"MODE","${'$'}patch":"delete"}]}]}}}}""", remove.body)
  }

  @Test
  fun envRefusesReferencesAndSaysWhereTheValueLives() {
    val secret = ObjectEdits.refusal(deployment, ObjectEdit.Env("web", "TOKEN", "x"))?.en()!!
    assertTrue(secret, secret.startsWith("TOKEN takes its value from the Secret shop-token (valueFrom)"))
    val removal = ObjectEdits.refusal(deployment, ObjectEdit.Env("web", "NODE", null))?.en()!!
    assertTrue(removal, removal.startsWith("NODE takes its value from the pod's field spec.nodeName (valueFrom)"))
    assertThrows(IllegalStateException::class.java) { ObjectEdits.patch(deployment, ObjectEdit.Env("web", "TOKEN", "x"), "41") }
  }

  @Test
  fun envRefusesWhatChangesNothing() {
    assertEquals("MODE already has this value.", ObjectEdits.refusal(deployment, ObjectEdit.Env("web", "MODE", "prod"))?.en())
    assertEquals("sidecar has no variable MODE to remove.", ObjectEdits.refusal(deployment, ObjectEdit.Env("sidecar", "MODE", null))?.en())
    assertEquals("Type the name of the variable.", ObjectEdits.refusal(deployment, ObjectEdit.Env("web", " ", "x"))?.en())
    assertEquals("A variable name has no space and no = in it.", ObjectEdits.refusal(deployment, ObjectEdit.Env("web", "A=B", "x"))?.en())
    assertNull(ObjectEdits.refusal(deployment, ObjectEdit.Env("web", "MODE", ""))?.en())
  }

  @Test
  fun labelsAndAnnotationsAreJsonMergePatches() {
    val set = ObjectEdits.patch(deployment, ObjectEdit.Meta(annotation = false, "tier", "front"), "41")
    assertFalse(set.strategic)
    assertEquals("""{"metadata":{"resourceVersion":"41","labels":{"tier":"front"}}}""", set.body)
    val remove = ObjectEdits.patch(deployment, ObjectEdit.Meta(annotation = true, "team", null), "41")
    assertFalse(remove.strategic)
    assertEquals("""{"metadata":{"resourceVersion":"41","annotations":{"team":null}}}""", remove.body)
    val free = ObjectEdits.patch(deployment, ObjectEdit.Meta(annotation = true, "example.com/note", "two words: fine"), "41")
    assertEquals("""{"metadata":{"resourceVersion":"41","annotations":{"example.com/note":"two words: fine"}}}""", free.body)
  }

  /** Under the prefixes of Kubernetes too, and set by a person: its reference of well-known keys says which. */
  @Test
  fun keysMadeForPeopleAreEditedUnderThePrefixesOfKubernetes() {
    val made =
      listOf(
        "pod-security.kubernetes.io/enforce",
        "nginx.ingress.kubernetes.io/proxy-body-size",
        "external-dns.alpha.kubernetes.io/hostname",
        "service.beta.kubernetes.io/aws-load-balancer-type",
        "storageclass.kubernetes.io/is-default-class",
        "cluster-autoscaler.kubernetes.io/safe-to-evict",
        "topology.kubernetes.io/zone",
        "kubernetes.io/description",
        "kubectl.kubernetes.io/default-container",
      )
    assertEquals(emptyList<String>(), made.filter { ObjectEdits.refusal(deployment, ObjectEdit.Meta(annotation = true, it, "x")) != null })
    val written = listOf("kubernetes.io/metadata.name", "kubectl.kubernetes.io/last-applied-configuration", "service.kubernetes.io/headless", "pv.kubernetes.io/provisioned-by", "myingress.kubernetes.io/x")
    assertEquals(written, written.filter { ObjectEdits.systemOwned(it) })
  }

  @Test
  fun keysKubernetesOwnsAreRefusedWithTheReason() {
    for (key in listOf("kubernetes.io/hostname", "node.kubernetes.io/instance-type", "node.k8s.io/x", "k8s.io/x", "deployment.kubernetes.io/revision")) {
      assertTrue(key, ObjectEdits.systemOwned(key))
      val said = ObjectEdits.refusal(deployment, ObjectEdit.Meta(annotation = false, key, "x"))?.en()!!
      assertTrue(said, said.contains("a prefix Kubernetes and its components own"))
    }
    val removal = ObjectEdits.refusal(deployment, ObjectEdit.Meta(annotation = true, "deployment.kubernetes.io/revision", null))?.en()!!
    assertTrue(removal, removal.startsWith("deployment.kubernetes.io/revision is under deployment.kubernetes.io/"))
    for (key in listOf("app", "example.com/kubernetes.io", "mykubernetes.io/x", "k8s.io", "argocd.argoproj.io/instance", "app.kubernetes.io/name", "node-role.kubernetes.io/worker")) assertFalse(key, ObjectEdits.systemOwned(key))
  }

  @Test
  fun labelsAreCheckedBeforeTheServerIsAsked() {
    assertEquals("Type the key of the label.", ObjectEdits.refusal(deployment, ObjectEdit.Meta(false, "", "x"))?.en())
    assertTrue(ObjectEdits.refusal(deployment, ObjectEdit.Meta(false, "not a key", "x"))?.en()!!.contains("is not a valid key"))
    assertTrue(ObjectEdits.refusal(deployment, ObjectEdit.Meta(false, "Bad_Prefix/x", "x"))?.en()!!.contains("is not a valid key"))
    assertTrue(ObjectEdits.refusal(deployment, ObjectEdit.Meta(false, "tier", "two words"))?.en()!!.startsWith("A label value is at most 63"))
    assertEquals("app already has this value.", ObjectEdits.refusal(deployment, ObjectEdit.Meta(false, "app", "shop"))?.en())
    assertEquals("This object has no label tier to remove.", ObjectEdits.refusal(deployment, ObjectEdit.Meta(false, "tier", null))?.en())
    assertEquals("This object has no annotation app to remove.", ObjectEdits.refusal(deployment, ObjectEdit.Meta(true, "app", null))?.en())
    assertNull(ObjectEdits.refusal(deployment, ObjectEdit.Meta(false, "tier", ""))?.en())
    assertNull(ObjectEdits.refusal(deployment, ObjectEdit.Meta(true, "team", "two words"))?.en())
  }

  @Test
  fun resourcesSetOrRemoveOneNumber() {
    val set = ObjectEdits.patch(deployment, ObjectEdit.Resources("web", "cpu", limit = true, "500m"), "41")
    assertTrue(set.strategic)
    assertEquals("""{"metadata":{"resourceVersion":"41"},"spec":{"template":{"spec":{"containers":[{"name":"web","resources":{"limits":{"cpu":"500m"}}}]}}}}""", set.body)
    val remove = ObjectEdits.patch(deployment, ObjectEdit.Resources("web", "memory", limit = false, null), "41")
    assertEquals("""{"metadata":{"resourceVersion":"41"},"spec":{"template":{"spec":{"containers":[{"name":"web","resources":{"requests":{"memory":null}}}]}}}}""", remove.body)
  }

  @Test
  fun resourcesRefuseWhatIsNotAQuantityOrChangesNothing() {
    for (q in listOf("100m", "0.5", "2", "128Mi", "1Gi", "1e3", ".5", "1.")) assertNull(q, ObjectEdits.refusal(deployment, ObjectEdit.Resources("sidecar", "cpu", false, q))?.en())
    for (q in listOf("", "lots", "128 Mi", "-1", "1mi", "100mm")) assertTrue(q, ObjectEdits.refusal(deployment, ObjectEdit.Resources("sidecar", "cpu", false, q))?.en()!!.contains("is not a quantity"))
    assertEquals("The cpu request of web is already 100m.", ObjectEdits.refusal(deployment, ObjectEdit.Resources("web", "cpu", false, "100m"))?.en())
    assertEquals("web has no cpu limit to remove.", ObjectEdits.refusal(deployment, ObjectEdit.Resources("web", "cpu", true, null))?.en())
    assertEquals("Only cpu and memory are edited here.", ObjectEdits.refusal(deployment, ObjectEdit.Resources("web", "nvidia.com/gpu", true, "1"))?.en())
  }

  @Test
  fun anObjectThatChangedSinceThePageReadItIsRefused() {
    val e = assertThrows(IllegalStateException::class.java) { ObjectEdits.patch(deployment, ObjectEdit.Image("web", "nginx:1.28"), "40") }
    assertEquals(ObjectEdits.CONFLICT.en(), e.en())
  }

  @Test
  fun theDiffShowsOnlyWhatTheDryRunChanged() {
    val after = obj(deployment.toString().replace("nginx:1.27", "nginx:1.28"))
    val diff = ObjectEdits.diff(deployment, after)
    assertEquals(listOf(DiffLine(DiffMark.REMOVED, "        image: nginx:1.27"), DiffLine(DiffMark.ADDED, "        image: nginx:1.28")), diff.filter { it.mark == DiffMark.REMOVED || it.mark == DiffMark.ADDED })
    assertEquals("spec › template › spec › containers › name: web", diff.first().text)
    assertTrue(ObjectEdits.diff(deployment, deployment).isEmpty())
  }

  @Test
  fun theDiffLeavesOutTheCountersEveryWriteMoves() {
    val before = obj("""{"kind":"ConfigMap","metadata":{"name":"c","generation":1,"resourceVersion":"7","labels":{"a":"b"}}}""")
    val after = obj("""{"kind":"ConfigMap","metadata":{"name":"c","generation":2,"resourceVersion":"8","labels":{"a":"c"}}}""")
    assertEquals("@@ metadata › labels\n  metadata:\n    name: c\n    labels:\n-     a: b\n+     a: c\n", LineDiff.text(ObjectEdits.diff(before, after)))
  }

  @Test
  fun theDiffOfASecretNeverShowsItsValues() {
    val secret = obj("""{"kind":"Secret","metadata":{"name":"s","resourceVersion":"1","labels":{"a":"b"}},"data":{"password":"aHVudGVyMg=="}}""")
    val after = obj("""{"kind":"Secret","metadata":{"name":"s","resourceVersion":"1","labels":{"a":"c"}},"data":{"password":"aHVudGVyMg=="}}""")
    val text = LineDiff.text(ObjectEdits.diff(secret, after))
    assertFalse(text, text.contains("aHVudGVyMg"))
    assertTrue(text, text.contains("-     a: b") && text.contains("+     a: c"))
  }

  @Test
  fun aMarkMovesOnlyWithTheValueTheEditWrites() {
    val env = ObjectEdit.Env("web", "MODE", "test")
    val image = ObjectEdit.Image("web", "nginx:1.28")
    val label = ObjectEdit.Meta(annotation = false, key = "app", value = "store")
    val request = ObjectEdit.Resources("web", "cpu", limit = false, quantity = "200m")
    val edits = listOf(env, image, label, request)
    val text = deployment.toString()
    fun moved(from: String, to: String): List<ObjectEdit> {
      assertTrue(from in text)
      val later = obj(text.replace(from, to))
      return edits.filter { ObjectEdits.mark(deployment, it) != ObjectEdits.mark(later, it) }
    }
    assertEquals(emptyList<ObjectEdit>(), moved("\"resourceVersion\":\"41\"", "\"resourceVersion\":\"42\""))
    assertEquals(emptyList<ObjectEdit>(), moved("envoy:1.31", "envoy:1.32"))
    assertEquals(listOf(env), moved("\"value\":\"prod\"", "\"value\":\"dev\""))
    assertEquals(listOf(image), moved("nginx:1.27", "nginx:1.27.1"))
    assertEquals(listOf(label), moved("\"app\":\"shop\"", "\"app\":\"mall\""))
    assertEquals(listOf(request), moved("\"cpu\":\"100m\"", "\"cpu\":\"150m\""))
  }

  @Test
  fun aMarkIsOfTheObjectNotOfWhatIsTyped() {
    assertEquals(ObjectEdits.mark(deployment, ObjectEdit.Env("web", "MODE", "a")), ObjectEdits.mark(deployment, ObjectEdit.Env("web", "MODE", null)))
    // A variable that points to a Secret and one set to nothing are both there; one nobody set is not.
    assertTrue(ObjectEdits.mark(deployment, ObjectEdit.Env("web", "TOKEN", null)).isNotEmpty())
    assertTrue(ObjectEdits.mark(deployment, ObjectEdit.Env("web", "EMPTY", null)).isNotEmpty())
    assertEquals("", ObjectEdits.mark(deployment, ObjectEdit.Env("web", "NEW", "x")))
    assertEquals("", ObjectEdits.mark(deployment, ObjectEdit.Image("gone", "x")))
  }

  @Test
  fun aMarkOfASecretKeySeesItsValueChangeAndHoldsNoneOfIt() {
    val before = obj("""{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db"},"data":{"password":"aHVudGVyMg==","user":"YXBw"}}""")
    val after = obj("""{"apiVersion":"v1","kind":"Secret","metadata":{"name":"db"},"data":{"password":"aHVudGVyMw==","user":"YXBw"}}""")
    val password = ObjectEdit.Data("password", null)
    assertTrue(ObjectEdits.mark(before, password) != ObjectEdits.mark(after, password))
    assertFalse("aHVudGVyMg" in ObjectEdits.mark(before, password))
    assertEquals(ObjectEdits.mark(before, ObjectEdit.Data("user", null)), ObjectEdits.mark(after, ObjectEdit.Data("user", null)))
  }
}
