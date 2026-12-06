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
  fun podTemplateEditsApplyToTheWorkloadsThatRollOneOut() {
    val all = ObjectEdits.Kind.entries
    assertEquals(all, ObjectEdits.kinds("apps", "Deployment"))
    assertEquals(all, ObjectEdits.kinds("apps", "StatefulSet"))
    assertEquals(all, ObjectEdits.kinds("apps", "DaemonSet"))
    val meta = listOf(ObjectEdits.Kind.LABEL, ObjectEdits.Kind.ANNOTATION)
    assertEquals(meta, ObjectEdits.kinds("", "ConfigMap"))
    assertEquals(meta, ObjectEdits.kinds("", "Node"))
    assertEquals(meta, ObjectEdits.kinds("batch", "CronJob"))
    assertEquals(meta, ObjectEdits.kinds("example.com", "Deployment"))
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
    assertEquals(listOf(DiffLine(DiffMark.REMOVED, "        image: \"nginx:1.27\""), DiffLine(DiffMark.ADDED, "        image: \"nginx:1.28\"")), diff.filter { it.mark == DiffMark.REMOVED || it.mark == DiffMark.ADDED })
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
}
