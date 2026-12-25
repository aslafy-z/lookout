package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** What a container's row says of its user, its privileges and its files. */
class ContainerSetupTest {
  private fun rows(container: String, pod: String = ""): List<String> {
    val raw = Json.parseToJsonElement("""{"kind":"Pod","metadata":{"name":"web-1"},"spec":{$pod"containers":[{"name":"web"$container}]}}""").jsonObject
    return KindPages.podContainers(raw, KubeClient.json.decodeFromJsonElement(KubePod.serializer(), raw)).single().spec.more.map { (label, value) -> "${label.en()}: ${value.en()}" }
  }

  private fun context(fields: String) = ""","securityContext":{$fields}"""

  @Test
  fun theUserIsTheContainersThenThePods() {
    val pod = """"securityContext":{"runAsUser":1000,"runAsGroup":2000,"runAsNonRoot":true},"""
    assertEquals(listOf("Runs as: user 1000 · group 2000"), rows("", pod))
    assertEquals(listOf("Runs as: root · group 2000"), rows(context(""""runAsUser":0"""), pod))
    assertEquals(listOf("Runs as: not root"), rows(context(""""runAsNonRoot":true""")))
    assertEquals("the image decides", emptyList<String>(), rows(""))
    assertEquals(listOf("Runs as: root · own user namespace"), rows(context(""""runAsUser":0"""), """"hostUsers":false,"""))
    assertEquals(listOf("Runs as: own user namespace"), rows("", """"hostUsers":false,"""))
  }

  @Test
  fun thePrivilegesSayWhatIsAddedAndWhatIsLeft() {
    assertEquals(listOf("Privileges: privileged"), rows(context(""""privileged":true,"capabilities":{"add":["SYS_TIME"]}""")))
    assertEquals(listOf("Privileges: adds NET_ADMIN, SYS_TIME"), rows(context(""""capabilities":{"add":["NET_ADMIN","SYS_TIME"]}""")))
    assertEquals(listOf("Privileges: only NET_BIND_SERVICE · own files read-only"), rows(context(""""readOnlyRootFilesystem":true,"capabilities":{"add":["NET_BIND_SERVICE"],"drop":["ALL"]}""")))
    assertEquals(listOf("Privileges: no capabilities"), rows(context(""""capabilities":{"drop":["all"]}""")))
    assertEquals("some of the usual ones", emptyList<String>(), rows(context(""""privileged":false,"allowPrivilegeEscalation":false,"capabilities":{"drop":["MKNOD"]}""")))
  }

  @Test
  fun eachMountSaysWhereItsFilesComeFrom() {
    val volumes =
      """"volumes":[{"name":"data","persistentVolumeClaim":{"claimName":"data-web-0"}},{"name":"conf","configMap":{"name":"web"}},{"name":"tls","secret":{"secretName":"web-tls"}},
        {"name":"host","hostPath":{"path":"/var/log","type":"Directory"}},{"name":"tmp","emptyDir":{"medium":"Memory"}},{"name":"all","projected":{"sources":[{"configMap":{"name":"a"}},{"secret":{"name":"b"}},{"serviceAccountToken":{"path":"t"}}]}},
        {"name":"kube-api-access-x","projected":{"sources":[]}}],"""
    fun mount(name: String, path: String, more: String = "") = """{"name":"$name","mountPath":"$path"$more}"""
    val mounts =
      listOf(
        mount("data", "/data"),
        mount("conf", "/etc/web/web.yaml", ""","subPath":"web.yaml","readOnly":true"""),
        mount("tls", "/tls"),
        mount("host", "/logs", ""","readOnly":true"""),
        mount("tmp", "/tmp"),
        mount("all", "/all"),
        mount("kube-api-access-x", "/var/run/secrets/kubernetes.io/serviceaccount"),
      )
    assertEquals(
      listOf(
        "Mounts: /data: pvc/data-web-0\n/etc/web/web.yaml: cm/web/web.yaml\n/tls: secret/web-tls\n/logs: hostPath /var/log, read-only\n/tmp: emptyDir in memory\n/all: cm/a + secret/b + serviceAccountToken"
      ),
      rows(""","volumeMounts":[${mounts.joinToString(",")}]""", volumes),
    )
  }

  @Test
  fun aClaimTemplateIsTheClaimOfEachPodAndALongListIsCut() {
    assertEquals(listOf("Mounts: /data: own claim data"), rows(""","volumeMounts":[{"name":"data","mountPath":"/data"}]"""))
    val many = (1..10).joinToString(",") { """{"name":"tmp","mountPath":"/$it"}""" }
    assertEquals("/8: emptyDir\n2 more", rows(""","volumeMounts":[$many]""", """"volumes":[{"name":"tmp","emptyDir":{}}],""").single().substringAfter("/7: emptyDir\n"))
  }
}
