package casa.nerds.lookout.kube

import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class RevisionsTest {
  private val now = Instant.parse("2026-12-24T12:00:00Z")

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun template(spec: String, metadata: String = "{}") = """{"metadata":$metadata,"spec":$spec}"""

  private fun web(rest: String = "", image: String = "web:2") = """{"containers":[{"name":"web","image":"$image"$rest}]}"""

  private fun deployment(revision: Long, template: String = template(web()), status: String = "{}") =
    json("""{"metadata":{"name":"web","namespace":"shop","uid":"d-1","annotations":{"deployment.kubernetes.io/revision":"$revision"}},"spec":{"template":$template},"status":$status}""")

  private fun replicaSet(revision: Long, created: String, template: String = template(web()), annotations: String = "") =
    json(
      """{"metadata":{"name":"web-$revision","namespace":"shop","creationTimestamp":"$created","annotations":{"deployment.kubernetes.io/revision":"$revision"$annotations},
      "ownerReferences":[{"kind":"Deployment","name":"web","uid":"d-1"}]},"spec":{"template":$template}}"""
    )

  private fun kept(revision: Long, created: String, template: String = template(web())) =
    json(
      """{"metadata":{"name":"db-$revision","namespace":"shop","creationTimestamp":"$created","ownerReferences":[{"kind":"StatefulSet","name":"db","uid":"s-1"}]},
      "revision":$revision,"data":{"spec":{"template":$template}}}"""
    )

  private fun revisionRow(kind: String, workload: JsonObject, vararg holders: JsonObject) =
    KindPages.workload(workload, kind, holders.toList(), now).en().rows.toMap()["Revision"]

  /** [workload] with who wrote its pod template, each at its time, and a controller that wrote its status last. */
  private fun written(workload: JsonObject, vararg writers: Pair<String, String>): JsonObject {
    val entries = writers.map { (manager, time) -> """{"manager":"$manager","time":"$time","fieldsV1":{"f:spec":{"f:template":{"f:spec":{}}}}}""" }
    val status = """{"manager":"kube-controller-manager","time":"2026-12-24T11:59:00Z","subresource":"status","fieldsV1":{"f:status":{}}}"""
    return JsonObject(workload + ("metadata" to JsonObject((workload["metadata"] as JsonObject) + ("managedFields" to Json.parseToJsonElement((entries + status).joinToString(",", "[", "]"))))))
  }

  @Test
  fun theOverviewSaysWhichProgramMadeTheRevision() {
    val sets = arrayOf(replicaSet(13, "2026-12-20T12:00:00Z"), replicaSet(14, "2026-12-24T11:48:01Z"))
    fun row(vararg writers: Pair<String, String>) = revisionRow("Deployment", written(deployment(14), *writers), *sets)
    assertEquals("14 · 11 min ago · by kubectl-edit", row("argocd-controller" to "2026-12-20T12:00:00Z", "kubectl-edit" to "2026-12-24T11:48:00Z"))
    assertEquals("14 · 11 min ago · by argocd-controller", row("argocd-controller" to "2026-12-24T11:48:01Z", "kubectl-edit" to "2026-12-20T12:00:00Z"))
    assertEquals("it wrote something else since", "14 · 11 min ago", row("argocd-controller" to "2026-12-24T11:55:00Z"))
    assertEquals("another wrote since, and may be the one", "14 · 11 min ago", row("kubectl-client-side-apply" to "2026-12-24T11:47:30Z", "argocd-controller" to "2026-12-24T11:55:00Z"))
    assertEquals("nobody close to it", "14 · 11 min ago", row("helm" to "2026-12-24T11:40:00Z"))
    assertEquals("two at the same time", "14 · 11 min ago", row("helm" to "2026-12-24T11:48:00Z", "kubectl-edit" to "2026-12-24T11:48:00Z"))
  }

  @Test
  fun theOverviewSaysWhenTheRevisionCame() {
    assertEquals("14 · 12 min ago", revisionRow("Deployment", deployment(14), replicaSet(13, "2026-12-20T12:00:00Z"), replicaSet(14, "2026-12-24T11:48:00Z")))
    val db = json("""{"metadata":{"name":"db","namespace":"shop","uid":"s-1"},"spec":{"template":${template(web())}}}""")
    assertEquals("3 · 2 d ago", revisionRow("StatefulSet", db, kept(2, "2026-12-01T12:00:00Z"), kept(3, "2026-12-22T12:00:00Z")))
  }

  @Test
  fun aRevisionTakenAgainIsNotAsOldAsItsReplicaSet() {
    val again = replicaSet(15, "2026-12-01T12:00:00Z", annotations = ""","deployment.kubernetes.io/revision-history":"13"""")
    val done = """{"conditions":[{"type":"Progressing","status":"True","reason":"NewReplicaSetAvailable","lastUpdateTime":"2026-12-24T11:55:00Z"}]}"""
    assertEquals("15 · 5 min ago", revisionRow("Deployment", deployment(15, status = done), replicaSet(14, "2026-12-24T11:00:00Z"), again))
    assertEquals("15", revisionRow("Deployment", deployment(15), replicaSet(14, "2026-12-24T11:00:00Z"), again))
    // A ControllerRevision keeps no such history: one made after it has a lower number.
    val db = json("""{"metadata":{"name":"db","namespace":"shop","uid":"s-1"}}""")
    assertEquals("3", revisionRow("StatefulSet", db, kept(2, "2026-12-22T12:00:00Z"), kept(3, "2026-12-01T12:00:00Z")))
  }

  /** The row of what the revision of [workload] changed, null without one. */
  private fun changedRow(kind: String, workload: JsonObject, vararg holders: JsonObject) = KindPages.workload(workload, kind, holders.toList(), now).en().rows.toMap()["Changed"]

  private val done = """{"replicas":1,"updatedReplicas":1,"readyReplicas":1,"availableReplicas":1}"""

  @Test
  fun aRecentRevisionSaysWhatItChangedOfTheOneBefore() {
    val before = template(web(""","env":[{"name":"LOG_LEVEL","value":"info"}]""", image = "registry.example:5000/web:1.4"))
    val after = template(web(""","env":[{"name":"LOG_LEVEL","value":"debug"}]""", image = "registry.example:5000/web:1.5"))
    val sets = arrayOf(replicaSet(12, "2026-12-01T12:00:00Z"), replicaSet(13, "2026-12-20T12:00:00Z", before), replicaSet(14, "2026-12-24T11:48:00Z", after))
    assertEquals("image 1.4 → 1.5 · env LOG_LEVEL", changedRow("Deployment", deployment(14, after, done), *sets))
    val db = json("""{"metadata":{"name":"db","namespace":"shop","uid":"s-1"},"spec":{"template":$after},"status":$done}""")
    assertEquals("image 1.4 → 1.5 · env LOG_LEVEL", changedRow("StatefulSet", db, kept(2, "2026-12-01T12:00:00Z", before), kept(3, "2026-12-24T11:48:00Z", after)))
  }

  @Test
  fun anOldRevisionSaysItOnlyWhileItRollsOut() {
    val sets = arrayOf(replicaSet(13, "2026-12-01T12:00:00Z", template(web(image = "web:1"))), replicaSet(14, "2026-12-22T12:00:00Z"))
    assertEquals(null, changedRow("Deployment", deployment(14, status = done), *sets))
    assertEquals("image 1 → 2", changedRow("Deployment", deployment(14, status = """{"replicas":2,"updatedReplicas":1,"readyReplicas":1}"""), *sets))
  }

  @Test
  fun aRevisionThatChangedNothingOrWhosePreviousIsGoneSaysNothing() {
    val new = replicaSet(14, "2026-12-24T11:48:00Z")
    assertEquals(null, changedRow("Deployment", deployment(14, status = done), new))
    assertEquals(null, changedRow("Deployment", deployment(14, status = done), replicaSet(13, "2026-12-20T12:00:00Z"), new))
  }

  @Test
  fun anImageSaysWhatOfItChanged() {
    fun changed(from: String, to: String) =
      changedRow("Deployment", deployment(2, status = done), replicaSet(1, "2026-12-20T12:00:00Z", template(web(image = from))), replicaSet(2, "2026-12-24T11:48:00Z", template(web(image = to))))
    assertEquals("image latest → 2", changed("web", "web:2"))
    assertEquals("image nginx:1 → caddy:2", changed("docker.io/library/nginx:1", "caddy:2"))
    assertEquals("the same tag, built again", "image @aaaaaaaaaaaa → @bbbbbbbbbbbb", changed("web:2@sha256:${"a".repeat(64)}", "web:2@sha256:${"b".repeat(64)}"))
  }

  @Test
  fun aRevisionThatChangedMuchSaysTheFirstAndHowManyMore() {
    val env = (1..6).joinToString(",") { """{"name":"V$it","value":"x"}""" }
    val row = changedRow("Deployment", deployment(2, status = done), replicaSet(1, "2026-12-20T12:00:00Z"), replicaSet(2, "2026-12-24T11:48:00Z", template(web(""","env":[$env]"""))))
    assertEquals("env V1 · env V2 · env V3 · env V4 · 2 more", row)
  }

  /** What going back from [now] to [then] changes. */
  private fun changes(now: String, then: String) = WorkloadWrites.rollbackTarget(deployment(2, now), listOf(replicaSet(1, "2026-12-01T12:00:00Z", then)))!!.changes

  @Test
  fun aRevisionSaysWhatDiffersFromNow() {
    val running = template(web(""","env":[{"name":"LOG_LEVEL","value":"debug"},{"name":"REGION","value":"eu"}],"resources":{"requests":{"cpu":"100m"},"limits":{"cpu":"1"}},"readinessProbe":{"httpGet":{"path":"/ready","port":80}}"""))
    val before = template(web(""","env":[{"name":"LOG_LEVEL","value":"info"},{"name":"REGION","value":"eu"},{"name":"TOKEN","value":"s3cret"}],"resources":{"requests":{"cpu":"100m"},"limits":{"cpu":"2"}},"readinessProbe":{"httpGet":{"path":"/","port":80}}""", image = "web:1"))
    assertEquals("names, never a value", listOf("image", "env LOG_LEVEL", "env TOKEN", "limits", "readinessProbe"), changes(running, before))
  }

  @Test
  fun aRevisionSaysWhichContainerAndWhichFieldOfThePodDiffer() {
    fun pod(proxy: String, volume: String) = """{"containers":[{"name":"web","image":"web:2"},{"name":"proxy","image":"$proxy"}],"volumes":[{"name":"conf","configMap":{"name":"$volume"}}],"nodeSelector":{"disk":"$volume"}}"""
    assertEquals(listOf("proxy image", "volume conf", "nodeSelector"), changes(template(pod("proxy:2", "b")), template(pod("proxy:1", "a"))))
    assertEquals(listOf("container proxy"), changes(template("""{"containers":[{"name":"web","image":"web:2"},{"name":"proxy","image":"proxy:2"}]}"""), template(web())))
  }

  @Test
  fun aRestartDiffersByItsAnnotationAndTheHashOfTheControllerIsNoDifference() {
    val restarted = template(web(), """{"labels":{"app":"web"},"annotations":{"kubectl.kubernetes.io/restartedAt":"2026-12-24T11:48:00Z"}}""")
    val before = template(web(), """{"creationTimestamp":null,"labels":{"app":"web","pod-template-hash":"abc"}}""")
    assertEquals(listOf("restartedAt"), changes(restarted, before))
    assertEquals(emptyList<String>(), changes(before, before))
  }

  @Test
  fun anEmptySelectorIsNotOneLeftOut() {
    fun apart(term: String) = template("""{"containers":[{"name":"web","image":"web:2"}],"affinity":{"podAntiAffinity":{"requiredDuringSchedulingIgnoredDuringExecution":[{"topologyKey":"zone"$term}]}}}""")
    // Of a term, `{}` is every namespace and none is the namespace of the pod.
    assertEquals(listOf("affinity"), changes(apart(""), apart(""","namespaceSelector":{}""")))
    assertEquals("null says none", emptyList<String>(), changes(apart(""), apart(""","namespaceSelector":null""")))
  }

  @Test
  fun aLongCauseIsCutAsALongAnnotationIsLeftOut() {
    val sets = listOf(replicaSet(1, "2026-12-01T12:00:00Z", annotations = ""","kubernetes.io/change-cause":"${"a".repeat(400)}""""))
    assertEquals(300, WorkloadWrites.rollbackTarget(deployment(2), sets)?.cause?.length)
  }

  @Test
  fun aRevisionKeepsTheCauseItsChangeWasGiven() {
    val sets = listOf(replicaSet(1, "2026-12-01T12:00:00Z", annotations = ""","kubernetes.io/change-cause":"new checkout""""))
    assertEquals("new checkout", WorkloadWrites.rollbackTarget(deployment(2), sets)?.cause)
  }
}
