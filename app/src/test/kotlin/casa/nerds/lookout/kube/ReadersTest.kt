package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Who reads a ConfigMap or a Secret, on its page. */
class ReadersTest {
  private fun json(text: String) = Json.decodeFromString(JsonObject.serializer(), text)

  /** A pod of the Deployment [app] whose container `app` started at [started]. */
  private fun pod(app: String, spec: String, started: String = "2026-12-24T08:00:00Z", phase: String = "Running", n: Int = 1) =
    json(
      """{"metadata":{"name":"$app-5d9-$n","namespace":"shop","labels":{"pod-template-hash":"5d9"},"ownerReferences":[{"kind":"ReplicaSet","name":"$app-5d9","controller":true}]},
         "spec":$spec,
         "status":{"phase":"$phase","containerStatuses":[{"name":"app","ready":true,"state":{"running":{"startedAt":"$started"}}}]}}"""
    )

  private val environment = """{"containers":[{"name":"app","envFrom":[{"configMapRef":{"name":"web"}}]}]}"""
  private val volume = """{"containers":[{"name":"app","volumeMounts":[{"name":"conf","mountPath":"/etc/web"}]}],"volumes":[{"name":"conf","configMap":{"name":"web"}}]}"""
  private val file = """{"containers":[{"name":"app","volumeMounts":[{"name":"conf","mountPath":"/etc/web.conf","subPath":"web.conf"}]}],"volumes":[{"name":"conf","projected":{"sources":[{"configMap":{"name":"web"}}]}}]}"""

  /** The ConfigMap `web`, its data last changed at 10:00 and its labels at 12:00 by another writer. */
  private val config =
    json(
      """{"metadata":{"name":"web","namespace":"shop","managedFields":[
           {"manager":"helm","time":"2026-12-20T10:00:00Z","fieldsV1":{"f:data":{"f:a":{}}}},
           {"manager":"kubectl-edit","time":"2026-12-24T10:00:00Z","fieldsV1":{"f:data":{"f:b":{}}}},
           {"manager":"labeller","time":"2026-12-24T12:00:00Z","fieldsV1":{"f:metadata":{"f:labels":{}}}}]},
         "data":{"a":"1","b":"2"}}"""
    )

  private fun rows(vararg pods: JsonObject) = Readers.list(config, "ConfigMap", pods.toList())!!.entries.map { Triple(it.title, it.detail?.en(), it.look) }

  @Test
  fun eachWorkloadThatReadsItSaysHow() {
    val none = pod("other", """{"containers":[{"name":"app","envFrom":[{"configMapRef":{"name":"web-2"}},{"secretRef":{"name":"web"}}]}]}""")
    val fresh = "2026-12-24T11:00:00Z"
    assertEquals(
      listOf(
        Triple("api", "Deployment · environment · 2 pods", false),
        Triple("front", "Deployment · volume · 1 pod", false),
        Triple("proxy", "Deployment · single file · 1 pod", false),
      ),
      rows(pod("proxy", file, fresh), pod("api", environment, fresh), pod("api", environment, fresh, n = 2), pod("front", volume, fresh), none),
    )
    val list = Readers.list(config, "ConfigMap", listOf(pod("api", environment, fresh)))!!
    assertEquals("Read by", list.title.en())
    assertEquals(Ref("Deployment", "shop", "api"), list.entries.single().target)
  }

  @Test
  fun aPodThatReadItAsItStartedRunsWithWhatItHeldThen() {
    val before = "2026-12-24T08:00:00Z"
    val after = "2026-12-24T10:00:05Z"
    assertEquals(
      listOf(
        Triple("proxy", "Deployment · single file · 1 of 1 pod started before the last change", true),
        Triple("api", "Deployment · environment · 1 of 2 pods started before the last change", true),
        // The kubelet writes the change in the volume of a pod that runs.
        Triple("front", "Deployment · volume · 1 pod", false),
      ).sortedWith(compareBy({ !it.third }, { it.first })),
      rows(pod("proxy", file, before), pod("api", environment, before), pod("api", environment, after, n = 2), pod("front", volume, before)),
    )
  }

  @Test
  fun aChangeWithoutADateBlamesNoPod() {
    val undated = json("""{"metadata":{"name":"web","namespace":"shop"},"data":{"a":"1"}}""")
    assertEquals(false, Readers.list(undated, "ConfigMap", listOf(pod("api", environment)))!!.entries.single().look)
  }

  @Test
  fun aSecretIsReadToPullImagesToo() {
    val secret = json("""{"metadata":{"name":"registry","namespace":"shop"},"type":"kubernetes.io/dockerconfigjson"}""")
    val list = Readers.list(secret, "Secret", listOf(pod("api", """{"containers":[{"name":"app"}],"imagePullSecrets":[{"name":"registry"}]}""")))!!
    assertEquals("Deployment · image pull · 1 pod", list.entries.single().detail?.en())
  }

  @Test
  fun aCertificateNoPodReadsSaysOnlyWhatNamesIt() {
    val certificate = json("""{"metadata":{"name":"web-tls","namespace":"shop"},"type":"kubernetes.io/tls"}""")
    assertNull(Readers.list(certificate, "Secret", emptyList()))
    assertTrue(Readers.aside(certificate, "Secret"))
    assertFalse("a release of Helm", Readers.aside(json("""{"metadata":{"name":"v3","namespace":"shop"},"type":"helm.sh/release.v1"}"""), "Secret"))
    val web = json("""{"metadata":{"name":"web","namespace":"shop"},"spec":{"replicas":0,"template":{"spec":{"volumes":[{"name":"tls","secret":{"secretName":"web-tls"}}]}}}}""")
    val named = Readers.named(NamedBy.of(listOf("Deployment" to web), Ref("Secret", "shop", "web-tls")))
    assertEquals("Named by" to listOf("web"), named?.let { it.title.en() to it.entries.map { e -> e.title } })
    assertNull(Readers.named(NamedBy.Found()))
    assertEquals("not told as named by none", listOf("Deployment"), Readers.named(NamedBy.Found(unread = listOf("Deployment")))?.unread)
  }

  @Test
  fun onlyAPodThatRunsReadsIt() {
    val list = Readers.list(config, "ConfigMap", listOf(pod("done", environment, phase = "Succeeded")))!!
    assertEquals(emptyList<Entry>(), list.entries)
    assertEquals("No pod reads it now", list.empty?.en())
    // A release of Helm or a certificate of an Ingress is not there for a pod to read.
    assertNull(Readers.list(json("""{"metadata":{"name":"sh.helm.release.v1.web.v3","namespace":"shop"},"type":"helm.sh/release.v1"}"""), "Secret", emptyList()))
    // The certificate authority every pod of the namespace mounts.
    assertNull(Readers.list(json("""{"metadata":{"name":"kube-root-ca.crt","namespace":"shop"},"data":{}}"""), "ConfigMap", listOf(pod("api", environment))))
  }
}
