package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YamlCreateTest {

  private fun obj(json: String) = KubeClient.json.parseToJsonElement(json).jsonObject

  private val catalog =
    ApiCatalog(
      listOf(
        ApiKind(ResourceType("Certificate", "cert-manager.io", "v1", "certificates", namespaced = true), "certificate", listOf("cert")),
        ApiKind(ResourceType("ClusterIssuer", "cert-manager.io", "v1", "clusterissuers", namespaced = false), "clusterissuer", emptyList()),
        ApiKind(ResourceType("Certificate", "other.example.com", "v1", "certificates", namespaced = true), "certificate", emptyList()),
      )
    )

  private fun ok(text: String, namespace: String = "shop") = (YamlCreate.read(text, catalog, namespace) as CreateRead.Ok).objects

  private fun bad(text: String) = YamlCreate.read(text, catalog, "shop") as CreateRead.Bad

  @Test
  fun aTextSplitsOnDocumentMarkersAndKeepsItsLines() {
    val docs = YamlCreate.split("a: 1\n---\nb: 2\n--- # second\n\nc: 3\n...\n")
    assertEquals(listOf(YamlDoc(1, "a: 1"), YamlDoc(3, "b: 2"), YamlDoc(5, "\nc: 3")), docs)
  }

  @Test
  fun emptyDocumentsAndCommentsAloneAreSkipped() {
    assertEquals(listOf(YamlDoc(4, "a: 1\n")), YamlCreate.split("---\n# only a comment\n---\na: 1\n"))
    assertEquals(emptyList<YamlDoc>(), YamlCreate.split(""))
    assertEquals(emptyList<YamlDoc>(), YamlCreate.split("---\n\n---\n"))
  }

  @Test
  fun aMarkerLineKeepsWhatFollowsIt() {
    assertEquals(listOf(YamlDoc(1, "    {a: 1}")), YamlCreate.split("--- {a: 1}"))
  }

  @Test
  fun aMarkerInsideABlockIsNotOneButAMarkerAtTheStartOfALineIs() {
    val docs = YamlCreate.split("data:\n  x: |\n    ---\n    y\n---\nb: 2\n")
    assertEquals(2, docs.size)
    assertEquals(6, docs[1].line)
  }

  @Test
  fun windowsLineEndsAreMarkersToo() {
    assertEquals(2, YamlCreate.split("a: 1\r\n---\r\nb: 2\r\n").size)
  }

  @Test
  fun eachDocumentGoesToTheCollectionOfItsKind() {
    val objects =
      ok(
        """
        apiVersion: v1
        kind: ConfigMap
        metadata:
          name: site
          namespace: web
        ---
        apiVersion: apps/v1
        kind: Deployment
        metadata:
          name: web
        ---
        apiVersion: v1
        kind: Namespace
        metadata:
          name: extra
        """.trimIndent()
      )
    assertEquals(listOf("/api/v1/namespaces/web/configmaps", "/apis/apps/v1/namespaces/shop/deployments", "/api/v1/namespaces"), objects.map { it.path })
    assertEquals(listOf(1, 2, 3), objects.map { it.document })
    assertEquals(listOf(1, 7, 12), objects.map { it.line })
    assertEquals(listOf("web", "shop", null), objects.map { it.namespace })
    assertEquals(listOf("site", "web", "extra"), objects.map { it.name })
  }

  private val list =
    """
    apiVersion: v1
    kind: List
    metadata:
      resourceVersion: ""
    items:
    - apiVersion: v1
      kind: ConfigMap
      metadata:
        name: site
        namespace: web
        resourceVersion: "3"
        uid: u-1
    - apiVersion: apps/v1
      kind: Deployment
      metadata:
        name: web
      status:
        replicas: 1
    """.trimIndent()

  @Test
  fun aListAsKubectlPrintsItGivesEachOfItsObjects() {
    val objects = ok("$list\n---\napiVersion: v1\nkind: Namespace\nmetadata:\n  name: extra\n")
    assertEquals(listOf("/api/v1/namespaces/web/configmaps", "/apis/apps/v1/namespaces/shop/deployments", "/api/v1/namespaces"), objects.map { it.path })
    assertEquals(listOf(1 to 6, 2 to 13, 3 to 20), objects.map { it.document to it.line })
    assertEquals("without what the API server wrote", obj("""{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"site","namespace":"web"}}"""), objects[0].obj)
    assertEquals(obj("""{"apiVersion":"apps/v1","kind":"Deployment","metadata":{"name":"web","namespace":"shop"}}"""), objects[1].obj)
    assertEquals(emptyList<NewObject>(), ok("apiVersion: v1\nkind: List\nitems: []\n"))
  }

  @Test
  fun aProblemInAListIsPointedAtInItsObject() {
    assertEquals(CreateRead.Bad(16, 2, CreateProblem.Missing("metadata.name")), bad(list.replace("name: web\n", "labels: {}\n")))
    assertEquals(CreateRead.Bad(14, 2, CreateProblem.UnknownKind("apps/v1", "Deploy")), bad(list.replace("kind: Deployment", "kind: Deploy")))
    assertEquals(CreateRead.Bad(4, 1, CreateProblem.Yaml(YamlProblem.NotAnObject)), bad("apiVersion: v1\nkind: List\nitems:\n- web\n"))
  }

  @Test
  fun aNamespacedObjectWithoutANamespaceTakesTheScreensAndSaysSoInItsBody() {
    val made = ok("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: site\n", namespace = "web").single()
    assertEquals("web", made.namespace)
    assertEquals(obj("""{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"site","namespace":"web"}}"""), made.obj)
  }

  @Test
  fun aClusterWideObjectLeavesAnyNamespaceOut() {
    val made = ok("apiVersion: cert-manager.io/v1\nkind: ClusterIssuer\nmetadata:\n  name: letsencrypt\n  namespace: web\nspec: {}\n").single()
    assertNull(made.namespace)
    assertEquals("/apis/cert-manager.io/v1/clusterissuers", made.path)
    assertEquals(obj("""{"apiVersion":"cert-manager.io/v1","kind":"ClusterIssuer","metadata":{"name":"letsencrypt"},"spec":{}}"""), made.obj)
  }

  @Test
  fun aCustomKindIsFoundByItsGroupAndSentInTheVersionItNames() {
    val made = ok("apiVersion: other.example.com/v1beta1\nkind: Certificate\nmetadata:\n  name: x\n").single()
    assertEquals("/apis/other.example.com/v1beta1/namespaces/shop/certificates", made.path)
    assertEquals("other.example.com", made.type.group)
  }

  @Test
  fun builtInKindsNeedNoCatalog() {
    val made = (YamlCreate.read("apiVersion: batch/v1\nkind: Job\nmetadata:\n  name: once\n", null, "default") as CreateRead.Ok).objects.single()
    assertEquals("/apis/batch/v1/namespaces/default/jobs", made.path)
  }

  @Test
  fun serverOwnedFieldsAreLeftOut() {
    val made = ok("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: site\n  uid: u-1\n  resourceVersion: \"3\"\n  creationTimestamp: x\nstatus:\n  a: 1\n").single()
    assertEquals(obj("""{"apiVersion":"v1","kind":"ConfigMap","metadata":{"name":"site","namespace":"shop"}}"""), made.obj)
  }

  @Test
  fun aGeneratedNameIsEnough() {
    val made = ok("apiVersion: batch/v1\nkind: Job\nmetadata:\n  generateName: once-\n").single()
    assertEquals("once-", made.name)
    assertTrue(made.generated)
  }

  @Test
  fun aMissingFieldIsPointedAtInItsDocument() {
    val missing = bad("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: a\n---\napiVersion: v1\nkind: ConfigMap\nmetadata:\n  labels: {}\n")
    // The fields of metadata start on the line after it: that is where the name goes.
    assertEquals(CreateRead.Bad(9, 2, CreateProblem.Missing("metadata.name")), missing)
    assertEquals(CreateRead.Bad(1, 1, CreateProblem.Missing("apiVersion")), bad("kind: ConfigMap\nmetadata:\n  name: a\n"))
    assertEquals(CreateRead.Bad(1, 1, CreateProblem.Missing("kind")), bad("apiVersion: v1\nmetadata:\n  name: a\n"))
    assertEquals(CreateProblem.Missing("metadata.name"), bad("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name:\n").problem)
  }

  @Test
  fun aNamespaceWithoutTheQuotesItNeedsIsRefusedNotReplaced() {
    fun of(ns: String) = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: a\n  namespace: $ns\n"
    for (ns in listOf("no", "on", "123", "1e3", "{a: b}")) assertEquals(ns, CreateRead.Bad(5, 1, CreateProblem.NotText("metadata.namespace")), bad(of(ns)))
    assertEquals("no", ok(of("\"no\"")).single().namespace)
    assertEquals("123", ok(of("'123'")).single().namespace)
    for (ns in listOf("", "null", "\"\"")) assertEquals(ns, "shop", ok(of(ns)).single().namespace)
    assertEquals(CreateRead.Bad(4, 1, CreateProblem.NotText("metadata.name")), bad("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: 12\n"))
  }

  @Test
  fun aKindTheClusterDoesNotServeIsPointedAt() {
    assertEquals(CreateRead.Bad(3, 1, CreateProblem.UnknownKind("example.com/v1", "Widget")), bad("metadata:\n  name: a\nkind: Widget\napiVersion: example.com/v1\n"))
    // The kind is there, but not in the group the document names.
    assertTrue(bad("apiVersion: v1\nkind: Deployment\nmetadata:\n  name: a\n").problem is CreateProblem.UnknownKind)
  }

  @Test
  fun aSyntaxErrorIsPointedAtItsLineInTheWholeText() {
    val error = bad("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: a\n---\napiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: b\n   namespace: web\n")
    assertEquals(10, error.line)
    assertEquals(2, error.document)
    assertTrue((error.problem as CreateProblem.Yaml).problem is YamlProblem.Syntax)
    assertEquals(CreateRead.Bad(6, 2, CreateProblem.Yaml(YamlProblem.NotAnObject)), bad("apiVersion: v1\nkind: Namespace\nmetadata:\n  name: a\n---\n- a\n"))
  }

  @Test
  fun whatTheParserCannotReadIsRefusedInItsDocument() {
    val first = "apiVersion: v1\nkind: Namespace\nmetadata:\n  name: a\n---\n"
    assertEquals(CreateRead.Bad(9, 2, CreateProblem.Yaml(YamlProblem.Character(0x7))), bad(first + "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: \u0007\n"))
    assertEquals(CreateRead.Bad(null, 2, CreateProblem.Yaml(YamlProblem.TooDeep)), bad(first + "data: " + "[".repeat(20_000) + "]".repeat(20_000) + "\n"))
  }

  @Test
  fun theSameObjectTwiceIsRefused() {
    val twice = bad("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: a\n---\napiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: a\n  namespace: shop\n")
    assertEquals(CreateRead.Bad(9, 2, CreateProblem.Twice(1)), twice)
    // Same name in another namespace, or of another kind, is another object.
    assertEquals(2, ok("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: a\n---\napiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: a\n  namespace: web\n").size)
    assertEquals(2, ok("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: a\n---\napiVersion: v1\nkind: Secret\nmetadata:\n  name: a\n").size)
  }

  @Test
  fun nothingToCreateIsAnEmptyList() {
    assertEquals(CreateRead.Ok(emptyList()), YamlCreate.read("# nothing\n", catalog, "shop"))
  }

  @Test
  fun theBodyIsTheObjectAsJson() {
    val made = ok("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: a\ndata:\n  k: v\n").single()
    assertEquals(made.obj, KubeClient.json.parseToJsonElement(YamlCreate.body(made.obj)).jsonObject)
    assertEquals(YamlCreate.body(made.obj), YamlCreate.shown(made.obj))
  }

  @Test
  fun theRequestShownHidesTheValuesOfASecret() {
    val secret = ok("apiVersion: v1\nkind: Secret\nmetadata:\n  name: a\n  annotations:\n    kubectl.kubernetes.io/last-applied-configuration: '{\"data\":{\"k\":\"djE=\"}}'\ndata:\n  k: djE=\nstringData:\n  p: hunter2\n").single()
    val shown = YamlCreate.shown(secret.obj)
    assertFalse(shown, "djE=" in shown)
    assertFalse(shown, "hunter2" in shown)
    val read = KubeClient.json.parseToJsonElement(shown).jsonObject
    assertEquals(JsonPrimitive(JsonPatch.MASK), read["data"]!!.jsonObject["k"])
    assertEquals(JsonPrimitive(JsonPatch.MASK), read["stringData"]!!.jsonObject["p"])
    assertTrue(YamlCreate.body(secret.obj).contains("hunter2"))
  }

  @Test
  fun aDuplicateLeavesOutWhatTheServerAndControllersWrote() {
    val service =
      obj(
        """
        {"apiVersion":"v1","kind":"Service",
         "metadata":{"name":"web","namespace":"shop","uid":"u","resourceVersion":"9","creationTimestamp":"t","generation":2,
           "labels":{"app":"web"},
           "annotations":{"note":"kept","kubectl.kubernetes.io/last-applied-configuration":"{}","deployment.kubernetes.io/revision":"3"},
           "ownerReferences":[{"kind":"Deployment","name":"x","uid":"o"}],
           "managedFields":[{"manager":"kubectl"}]},
         "spec":{"clusterIP":"10.0.0.5","clusterIPs":["10.0.0.5"],"type":"NodePort","selector":{"app":"web"},
           "ports":[{"port":80,"nodePort":30080,"targetPort":8080}]},
         "status":{"loadBalancer":{}}}
        """
      )
    assertEquals(
      obj(
        """
        {"apiVersion":"v1","kind":"Service",
         "metadata":{"name":"web-copy","namespace":"shop","labels":{"app":"web"},"annotations":{"note":"kept"}},
         "spec":{"type":"NodePort","selector":{"app":"web"},"ports":[{"port":80,"targetPort":8080}]}}
        """
      ),
      YamlCreate.duplicate(service),
    )
  }

  @Test
  fun aDuplicateOfAServiceStaysHeadlessAndLeavesThePortsOfTheOriginal() {
    fun copied(spec: String) = YamlCreate.duplicate(obj("""{"apiVersion":"v1","kind":"Service","metadata":{"name":"db"},"spec":$spec}"""))["spec"]
    val headless = """{"clusterIP":"None","clusterIPs":["None"],"selector":{"app":"db"},"ports":[{"port":5432}]}"""
    assertEquals(obj(headless), copied(headless))
    assertEquals(
      obj("""{"type":"LoadBalancer","externalTrafficPolicy":"Local","ports":[{"port":443}]}"""),
      copied("""{"type":"LoadBalancer","externalTrafficPolicy":"Local","healthCheckNodePort":31245,"clusterIP":"10.0.0.6","clusterIPs":["10.0.0.6"],"ports":[{"port":443,"nodePort":30443}]}"""),
    )
  }

  @Test
  fun aDuplicateOfAPodOrAClaimIsNotTiedToWhereTheOriginalRuns() {
    val pod = obj("""{"apiVersion":"v1","kind":"Pod","metadata":{"name":"p","namespace":"a","labels":{"app":"x","pod-template-hash":"abc"}},"spec":{"nodeName":"n1","containers":[]}}""")
    assertEquals(obj("""{"apiVersion":"v1","kind":"Pod","metadata":{"name":"p-copy","namespace":"a","labels":{"app":"x"}},"spec":{"containers":[]}}"""), YamlCreate.duplicate(pod))
    val claim = obj("""{"apiVersion":"v1","kind":"PersistentVolumeClaim","metadata":{"name":"c","annotations":{"pv.kubernetes.io/bind-completed":"yes","volume.kubernetes.io/storage-provisioner":"x"}},"spec":{"volumeName":"pv-1","resources":{}}}""")
    assertEquals(obj("""{"apiVersion":"v1","kind":"PersistentVolumeClaim","metadata":{"name":"c-copy"},"spec":{"resources":{}}}"""), YamlCreate.duplicate(claim))
  }

  @Test
  fun aDuplicateOfAJobLetsTheServerPickItsSelector() {
    val job =
      obj(
        """
        {"apiVersion":"batch/v1","kind":"Job","metadata":{"name":"j","labels":{"batch.kubernetes.io/controller-uid":"u","batch.kubernetes.io/job-name":"j","controller-uid":"u","job-name":"j","team":"a"}},
         "spec":{"selector":{"matchLabels":{"batch.kubernetes.io/controller-uid":"u"}},
           "template":{"metadata":{"labels":{"batch.kubernetes.io/controller-uid":"u","batch.kubernetes.io/job-name":"j","controller-uid":"u","job-name":"j","team":"a"}},"spec":{}}}}
        """
      )
    assertEquals(
      obj("""{"apiVersion":"batch/v1","kind":"Job","metadata":{"name":"j-copy","labels":{"team":"a"}},"spec":{"template":{"metadata":{"labels":{"team":"a"}},"spec":{}}}}"""),
      YamlCreate.duplicate(job),
    )
    // A selector set by hand stays.
    val manual = obj("""{"apiVersion":"batch/v1","kind":"Job","metadata":{"name":"j"},"spec":{"manualSelector":true,"selector":{"matchLabels":{"a":"b"}}}}""")
    assertEquals(obj("""{"manualSelector":true,"selector":{"matchLabels":{"a":"b"}}}"""), YamlCreate.duplicate(manual)["spec"])
  }

  @Test
  fun aDuplicateOfAGeneratedNameKeepsTheGenerator() {
    val pod = obj("""{"apiVersion":"v1","kind":"Pod","metadata":{"name":"web-7d9f-x2","generateName":"web-7d9f-"},"spec":{}}""")
    assertEquals(obj("""{"generateName":"web-7d9f-"}"""), YamlCreate.duplicate(pod)["metadata"])
  }

  @Test
  fun anObjectMadeAgainKeepsItsNameAndNothingOfItsDeletion() {
    val pod =
      obj(
        """
        {"apiVersion":"v1","kind":"Pod","metadata":{"name":"web-x2","generateName":"web-","namespace":"shop","uid":"u","deletionTimestamp":"2026-12-23T10:00:00Z","deletionGracePeriodSeconds":30,
         "finalizers":["foregroundDeletion","example.com/hold"]},"spec":{"nodeName":"n1"}}
        """
      )
    assertEquals(obj("""{"name":"web-x2","namespace":"shop","finalizers":["example.com/hold"]}"""), YamlCreate.duplicate(pod, again = true)["metadata"])
    val claim = obj("""{"apiVersion":"v1","kind":"PersistentVolumeClaim","metadata":{"name":"c","finalizers":["foregroundDeletion"]},"spec":{"volumeName":"pv-1"}}""")
    assertEquals(obj("""{"apiVersion":"v1","kind":"PersistentVolumeClaim","metadata":{"name":"c"},"spec":{}}"""), YamlCreate.duplicate(claim, again = true))
  }

  @Test
  fun aDuplicateReadsBackAsOneObjectToCreate() {
    val deployment = obj("""{"apiVersion":"apps/v1","kind":"Deployment","metadata":{"name":"web","namespace":"shop","uid":"u"},"spec":{"replicas":2}}""")
    val made = ok(YamlEdit.write(YamlCreate.duplicate(deployment))).single()
    assertEquals("web-copy", made.name)
    assertEquals("/apis/apps/v1/namespaces/shop/deployments", made.path)
  }

  @Test
  fun aSkeletonNamesTheKindAndTheNamespace() {
    assertEquals("apiVersion: apps/v1\nkind: Deployment\nmetadata:\n  name: \n  namespace: shop\n", YamlCreate.skeleton(ResourceTypes.forKind("Deployment"), "shop"))
    assertEquals("apiVersion: v1\nkind: Namespace\nmetadata:\n  name: \n", YamlCreate.skeleton(ResourceTypes.forKind("Namespace"), "shop"))
    assertEquals("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: \n", YamlCreate.skeleton(ResourceTypes.forKind("ConfigMap"), null))
    assertEquals("", YamlCreate.skeleton(null, "shop"))
  }
}
