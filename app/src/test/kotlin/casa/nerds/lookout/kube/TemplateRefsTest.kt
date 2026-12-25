package casa.nerds.lookout.kube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class TemplateRefsTest {

  private fun json(text: String) = Json.decodeFromString(JsonObject.serializer(), text)

  private val podSpec =
    """
    {"initContainers":[{"name":"init","envFrom":[{"configMapRef":{"name":"init-env"}}]}],
     "containers":[{"name":"app",
       "envFrom":[{"configMapRef":{"name":"app-env"}},{"secretRef":{"name":"app-creds"}}],
       "env":[{"name":"A","value":"x"},
              {"name":"B","valueFrom":{"configMapKeyRef":{"name":"app-env","key":"b"}}},
              {"name":"C","valueFrom":{"secretKeyRef":{"name":"db","key":"password"}}},
              {"name":"D","valueFrom":{"fieldRef":{"fieldPath":"metadata.name"}}}]}],
     "imagePullSecrets":[{"name":"registry"}],
     "volumes":[{"name":"conf","configMap":{"name":"app-conf"}},
                {"name":"tls","secret":{"secretName":"app-tls"}},
                {"name":"data","persistentVolumeClaim":{"claimName":"app-data"}},
                {"name":"both","projected":{"sources":[{"configMap":{"name":"extra"}},{"secret":{"name":"extra-key"}},{"serviceAccountToken":{"path":"token"}}]}},
                {"name":"kube-api-access-x","projected":{"sources":[{"configMap":{"name":"kube-root-ca.crt"}}]}},
                {"name":"tmp","emptyDir":{}}]}
    """

  @Test
  fun aPodSpecNamesEachConfigMapSecretAndClaimOnce() {
    val refs = TemplateRefs.of(json(podSpec), "media")
    assertEquals(
      listOf(
        Ref("ConfigMap", "media", "app-conf"),
        Ref("Secret", "media", "app-tls"),
        Ref("PersistentVolumeClaim", "media", "app-data"),
        Ref("ConfigMap", "media", "extra"),
        Ref("Secret", "media", "extra-key"),
        Ref("ConfigMap", "media", "init-env"),
        Ref("ConfigMap", "media", "app-env"),
        Ref("Secret", "media", "app-creds"),
        Ref("Secret", "media", "db"),
        Ref("Secret", "media", "registry"),
      ),
      refs,
    )
  }

  @Test
  fun eachKindHasItsPodSpecWhereItKeepsIt() {
    val spec = """{"containers":[{"name":"c","envFrom":[{"configMapRef":{"name":"env"}}]}]}"""
    val env = listOf(Ref("ConfigMap", "jig", "env"))
    assertEquals(env, TemplateRefs.of(TemplateRefs.podSpec(json("""{"spec":$spec}"""), "Pod"), "jig"))
    assertEquals(env, TemplateRefs.of(TemplateRefs.podSpec(json("""{"spec":{"template":{"spec":$spec}}}"""), "Job"), "jig"))
    assertEquals(env, TemplateRefs.of(TemplateRefs.podSpec(json("""{"spec":{"jobTemplate":{"spec":{"template":{"spec":$spec}}}}}"""), "CronJob"), "jig"))
    assertEquals(emptyList<Ref>(), TemplateRefs.of(null, "jig"))
  }

  @Test
  fun aPodListGivesWhatEachPodReadsByName() {
    val list = json("""{"items":[{"metadata":{"name":"web-1"},"spec":$podSpec},{"metadata":{"name":"bare"},"spec":{"containers":[{"name":"app"}]}}]}""")
    val byPod = TemplateRefs.byPod(list, "media")
    assertEquals(setOf("web-1", "bare"), byPod.keys)
    assertEquals(true, Ref("PersistentVolumeClaim", "media", "app-data") in byPod.getValue("web-1"))
    assertEquals(emptyList<Ref>(), byPod.getValue("bare"))
  }

  @Test
  fun aWorkloadTellsTheLabelsOfThePodsItMakes() {
    fun obj(text: String) = Json.parseToJsonElement(text) as JsonObject
    val template = """{"template": {"metadata": {"labels": {"app": "sweep"}}}}"""
    assertEquals(mapOf("app" to "sweep"), TemplateRefs.podLabels(obj("""{"spec": $template}"""), "Deployment"))
    assertEquals(mapOf("app" to "sweep"), TemplateRefs.podLabels(obj("""{"spec": {"jobTemplate": {"spec": $template}}}"""), "CronJob"))
    assertEquals(emptyMap<String, String>(), TemplateRefs.podLabels(obj("""{"spec": {"jobTemplate": {"spec": {"template": {}}}}}"""), "CronJob"))
  }

  @Test
  fun aWorkloadStoppedOrEndedMakesNoPods() {
    fun makes(kind: String, text: String) = TemplateRefs.createsPods(Json.parseToJsonElement(text) as JsonObject, kind)
    assertEquals(listOf(true, false, true), listOf("""{"spec": {"replicas": 2}}""", """{"spec": {"replicas": 0}}""", """{"spec": {}}""").map { makes("Deployment", it) })
    assertEquals(listOf(true, false), listOf("""{"spec": {"suspend": false}}""", """{"spec": {"suspend": true}}""").map { makes("CronJob", it) })
    val ended = """{"spec": {}, "status": {"conditions": [{"type": "Complete", "status": "True"}]}}"""
    assertEquals(listOf(true, false, false), listOf("""{"spec": {}}""", """{"spec": {"suspend": true}}""", ended).map { makes("Job", it) })
  }

  @Test
  fun theClassesAPodNamesAreObjectsOfTheCluster() {
    assertEquals(
      listOf(Ref("PriorityClass", null, "platform-high", "scheduling.k8s.io"), Ref("RuntimeClass", null, "gvisor", "node.k8s.io")),
      TemplateRefs.classes(json("""{"priorityClassName":"platform-high","runtimeClassName":"gvisor","containers":[]}""")),
    )
    assertEquals(emptyList<Ref>(), TemplateRefs.classes(json("""{"priorityClassName":"","containers":[]}""")))
    assertEquals(emptyList<Ref>(), TemplateRefs.classes(null))
  }
}
