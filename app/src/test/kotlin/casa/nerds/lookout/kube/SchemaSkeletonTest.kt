package casa.nerds.lookout.kube

import casa.nerds.lookout.text.English
import java.io.File
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The documents under `openapi/` were read from a kind cluster (Kubernetes 1.37, the Gateway
 * API 1.5.1 CRDs, `dev/skeleton/crd.yaml`) by `dev/skeleton/capture.py`: only the schemas the
 * tested kinds reach, without descriptions. `crd/backups.skeleton.lookout.test.json` is the
 * CRD of `dev/skeleton/crd.yaml` as that cluster serves it.
 */
class SchemaSkeletonTest {

  private fun obj(json: String) = KubeClient.json.parseToJsonElement(json).jsonObject

  private fun resource(path: String): JsonObject = obj(javaClass.getResource(path)!!.readText())

  private fun body(type: ResourceType): SchemaSkeleton.Node.Fields? {
    val file = if (type.group.isEmpty()) "api_${type.version}" else "apis_${type.group}_${type.version}"
    return SchemaSkeleton.fromOpenApi(resource("/openapi/$file.json"), type.group, type.version, type.kind)
  }

  private fun text(type: ResourceType, namespace: String? = "shop"): String = SchemaSkeleton.text(type, namespace, body(type)!!, English::of)

  @Test
  fun anHttpRouteHasARuleWithTheFieldsItsItemsNeed() {
    assertEquals(
      """
      |apiVersion: gateway.networking.k8s.io/v1
      |kind: HTTPRoute
      |metadata:
      |  name: <name>
      |  namespace: shop
      |spec:
      |  # optional: hostnames
      |  parentRefs:
      |  - name: <name>
      |  rules:
      |  - backendRefs:
      |    - name: <name>
      |      port: <port>
      |    matches:
      |    - path:
      |        type: PathPrefix  # one of: Exact, PathPrefix, RegularExpression
      |        value: /
      |"""
        .trimMargin(),
      text(type("HTTPRoute")),
    )
  }

  @Test
  fun aDeploymentHasAContainerAndPodLabelsItsSelectorMatches() {
    assertEquals(
      """
      |apiVersion: apps/v1
      |kind: Deployment
      |metadata:
      |  name: <name>
      |  namespace: shop
      |spec:
      |  # optional: minReadySeconds, paused,
      |  #   progressDeadlineSeconds, replicas,
      |  #   revisionHistoryLimit, strategy
      |  selector:
      |    matchLabels:
      |      app: <app>
      |  template:
      |    metadata:
      |      labels:
      |        app: <app>
      |    spec:
      |      containers:
      |      - image: <image>
      |        name: <name>
      |"""
        .trimMargin(),
      text(type("Deployment")),
    )
  }

  @Test
  fun oneOfWritesTheFirstBranchAndNamesEveryBranch() {
    val expected =
      """
      |apiVersion: skeleton.lookout.test/v1
      |kind: Backup
      |metadata:
      |  name: <name>
      |spec:
      |  # optional: suspend
      |  hooks:
      |  - command:
      |    - <command>
      |  mode: Full  # one of: Full, Incremental
      |  options: {}
      |  retention: <retention>
      |  schedule: <schedule>
      |  target:
      |    # exactly one of: volume | bucket
      |    volume:
      |      claimName: <claimName>
      |"""
        .trimMargin()
    val backup = type("Backup")
    assertEquals(expected, text(backup, namespace = null))
    // A cluster that does not serve the OpenAPI document: the CRD gives the same skeleton.
    val fromCrd = SchemaSkeleton.fromCrd(resource("/crd/backups.skeleton.lookout.test.json"), "v1")!!
    assertEquals(expected, SchemaSkeleton.text(backup, null, fromCrd, English::of))
  }

  @Test
  fun everySkeletonIsRefusedUntilItsPlaceholdersAreFilled() {
    val catalog = ApiCatalog(KINDS.map { ApiKind(it, it.kind.lowercase(), emptyList()) })
    for (type in KINDS) {
      val text = text(type)
      val bad = YamlCreate.read(text, catalog, "shop") as CreateRead.Bad
      assertTrue("${type.kind}: ${bad.problem}", bad.problem is CreateProblem.Placeholder)
      val filled = YamlCreate.read(filled(text), catalog, "shop")
      assertTrue("${type.kind}: $filled", filled is CreateRead.Ok)
    }
  }

  @Test
  fun aPlaceholderIsPointedAtByItsLine() {
    val text = text(type("Deployment")).replace("<name>", "web").replace("<app>", "web")
    val bad = YamlCreate.read(text, null, "shop") as CreateRead.Bad
    assertEquals(CreateProblem.Placeholder("<image>"), bad.problem)
    assertEquals(text.lines().indexOfFirst { "<image>" in it } + 1, bad.line)
  }

  @Test
  fun aValueThatOnlyLooksLikeAPlaceholderIsKept() {
    val text = "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: web\ndata:\n  greeting: <name>\n  name: <none>\n"
    assertTrue(YamlCreate.read(text, null, "shop") is CreateRead.Ok)
  }

  @Test
  fun aSchemaThatRefersToItselfStops() {
    val doc =
      obj(
        """{"components":{"schemas":{
        |"t.Tree":{"x-kubernetes-group-version-kind":[{"group":"t.test","version":"v1","kind":"Tree"}],"required":["spec"],"properties":{"spec":{"${'$'}ref":"#/components/schemas/t.Node"}}},
        |"t.Node":{"type":"object","required":["label","child"],"properties":{"label":{"type":"string"},"child":{"${'$'}ref":"#/components/schemas/t.Node"}}}}}}"""
          .trimMargin()
      )
    val body = SchemaSkeleton.fromOpenApi(doc, "t.test", "v1", "Tree")!!
    assertEquals(
      "apiVersion: t.test/v1\nkind: Tree\nmetadata:\n  name: <name>\nspec:\n  label: <label>\n  child: {}\n",
      SchemaSkeleton.text(ResourceType("Tree", "t.test", "v1", "trees", false), "shop", body, English::of),
    )
  }

  @Test
  fun aKindTheDocumentDoesNotDescribeHasNoSkeleton() {
    assertNull(SchemaSkeleton.fromOpenApi(resource("/openapi/apis_apps_v1.json"), "apps", "v1", "Rollout"))
    assertNull(SchemaSkeleton.fromCrd(resource("/crd/backups.skeleton.lookout.test.json"), "v2"))
  }

  /**
   * Writes each skeleton, filled, to the directory `LOOKOUT_SKELETON_OUT` names, in the
   * namespace `LOOKOUT_SKELETON_NS`: `dev/skeleton/check.sh` then creates them in a dry run.
   */
  @Test
  fun dump() {
    val out = System.getenv("LOOKOUT_SKELETON_OUT")
    assumeTrue("set LOOKOUT_SKELETON_OUT to write the filled skeletons", out != null)
    val dir = File(out!!).apply { mkdirs() }
    for (type in KINDS) File(dir, "${type.kind.lowercase()}.yaml").writeText(filled(text(type, System.getenv("LOOKOUT_SKELETON_NS") ?: "shop")))
  }

  private fun type(kind: String) = KINDS.first { it.kind == kind }

  /** [text] with each placeholder replaced by a value its field takes. */
  private fun filled(text: String): String = Regex("<([A-Za-z]+)>").replace(text) { FILL[it.groupValues[1]] ?: "sk-${it.groupValues[1].lowercase()}" }

  private companion object {
    val KINDS =
      listOf(
        ResourceType("Pod", "", "v1", "pods", true),
        ResourceType("Service", "", "v1", "services", true),
        ResourceType("ConfigMap", "", "v1", "configmaps", true),
        ResourceType("PersistentVolumeClaim", "", "v1", "persistentvolumeclaims", true),
        ResourceType("Deployment", "apps", "v1", "deployments", true),
        ResourceType("StatefulSet", "apps", "v1", "statefulsets", true),
        ResourceType("DaemonSet", "apps", "v1", "daemonsets", true),
        ResourceType("Job", "batch", "v1", "jobs", true),
        ResourceType("CronJob", "batch", "v1", "cronjobs", true),
        ResourceType("Ingress", "networking.k8s.io", "v1", "ingresses", true),
        ResourceType("NetworkPolicy", "networking.k8s.io", "v1", "networkpolicies", true),
        ResourceType("RoleBinding", "rbac.authorization.k8s.io", "v1", "rolebindings", true),
        ResourceType("HTTPRoute", "gateway.networking.k8s.io", "v1", "httproutes", true),
        ResourceType("Gateway", "gateway.networking.k8s.io", "v1", "gateways", true),
        ResourceType("Backup", "skeleton.lookout.test", "v1", "backups", true),
      )

    val FILL =
      mapOf(
        "image" to "registry.k8s.io/pause:3.10",
        "app" to "sk",
        "port" to "80",
        "number" to "80",
        "retention" to "7",
        "storage" to "1Gi",
        "schedule" to "\"0 * * * *\"",
        "path" to "/",
        "kind" to "ClusterRole",
        "protocol" to "HTTP",
        "command" to "\"true\"",
      )
  }
}
