package casa.nerds.lookout.kube

import casa.nerds.lookout.text.English
import casa.nerds.lookout.ui.objects.YamlGhosts
import java.io.File
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

  private fun skeleton(type: ResourceType, namespace: String? = "shop"): SchemaSkeleton.Skeleton = SchemaSkeleton.text(type, namespace, body(type)!!, say = English::of)

  /** The skeleton of [type] as the editor draws it, each hint in «» after its key. */
  private fun text(type: ResourceType, namespace: String? = "shop"): String = drawn(skeleton(type, namespace))

  private fun drawn(skeleton: SchemaSkeleton.Skeleton): String {
    var text = skeleton.text
    for (g in YamlGhosts(skeleton.hints).of(text).reversed()) text = text.substring(0, g.offset) + "«" + g.text + "»" + text.substring(g.offset)
    return text
  }

  @Test
  fun anHttpRouteHasARuleWithTheFieldsItsItemsNeed() {
    assertEquals(
      """
      |apiVersion: gateway.networking.k8s.io/v1
      |kind: HTTPRoute
      |metadata:
      |  name: «<name>»
      |  namespace: shop
      |spec:
      |  # optional: hostnames
      |  parentRefs:
      |  - name: «<name>»
      |  rules:
      |  - backendRefs:
      |    - name: «<name>»
      |      port: «<port>»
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
      |  name: «<name>»
      |  namespace: shop
      |spec:
      |  # optional: minReadySeconds, paused,
      |  #   progressDeadlineSeconds, replicas,
      |  #   revisionHistoryLimit, strategy
      |  selector:
      |    matchLabels:
      |      app: «<app>»
      |  template:
      |    metadata:
      |      labels:
      |        app: «<app>»
      |    spec:
      |      containers:
      |      - image: «<image>»
      |        name: «<name>»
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
      |  name: «<name>»
      |spec:
      |  # optional: suspend
      |  hooks:
      |  - command:
      |    - «<command>»
      |  mode: «Full | Incremental»
      |  options: {}
      |  retention: «<retention>»
      |  schedule: «<schedule>»
      |  target:
      |    # exactly one of: volume | bucket
      |    volume:
      |      claimName: «<claimName>»
      |"""
        .trimMargin()
    val backup = type("Backup")
    assertEquals(expected, text(backup, namespace = null))
    // A cluster that does not serve the OpenAPI document: the CRD gives the same skeleton.
    val fromCrd = SchemaSkeleton.fromCrd(resource("/crd/backups.skeleton.lookout.test.json"), "v1")!!
    assertEquals(expected, drawn(SchemaSkeleton.text(backup, null, fromCrd, say = English::of)))
  }

  @Test
  fun everySkeletonIsAcceptedOnceItsEmptyValuesAreFilled() {
    val catalog = ApiCatalog(KINDS.map { ApiKind(it, it.kind.lowercase(), emptyList()) })
    for (type in KINDS) {
      val skeleton = skeleton(type)
      val ghosts = YamlGhosts(skeleton.hints)
      assertTrue(type.kind, ghosts.of(skeleton.text).isNotEmpty())
      val filled = filled(skeleton)
      assertTrue(type.kind, ghosts.of(filled).isEmpty())
      val read = YamlCreate.read(filled, catalog, "shop")
      assertTrue("${type.kind}: $read", read is CreateRead.Ok)
    }
  }

  @Test
  fun theTextHoldsNoHint() {
    // What is copied, found or sent is the text: the hints are drawn beside it only.
    for (type in KINDS) {
      val skeleton = skeleton(type)
      assertTrue(type.kind, skeleton.hints.isNotEmpty())
      for (hint in skeleton.hints.values) assertFalse("${type.kind}: ${hint.text}", skeleton.text.lines().any { it.trimEnd().endsWith(hint.text) })
      assertFalse(type.kind, '<' in skeleton.text)
    }
  }

  @Test
  fun anEmptyValueReadsAsNullAndAValueWithAnAngleBracketIsAValue() {
    val skeleton = skeleton(type("Service"))
    val read = YamlCreate.read(skeleton.text.replace("  name: \n", "  name: web\n"), null, "shop") as CreateRead.Ok
    assertEquals("null", read.objects.single().obj["spec"].toString().substringAfter("\"port\":").substringBefore("}"))
    val typed = YamlCreate.read("apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: web\ndata:\n  greeting: <name>\n", null, "shop")
    assertTrue(typed is CreateRead.Ok)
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
      "apiVersion: t.test/v1\nkind: Tree\nmetadata:\n  name: «<name>»\nspec:\n  label: «<label>»\n  child: {}\n",
      drawn(SchemaSkeleton.text(ResourceType("Tree", "t.test", "v1", "trees", false), "shop", body, say = English::of)),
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
    for (type in KINDS) File(dir, "${type.kind.lowercase()}.yaml").writeText(filled(skeleton(type, System.getenv("LOOKOUT_SKELETON_NS") ?: "shop")))
  }

  private fun type(kind: String) = KINDS.first { it.kind == kind }

  /** The text of [skeleton] with each empty value filled: a value its field takes, or the first it may take. */
  private fun filled(skeleton: SchemaSkeleton.Skeleton): String {
    var text = skeleton.text
    for (g in YamlGhosts(skeleton.hints).of(text).reversed()) {
      val value = FILL[g.field] ?: g.text.takeIf { " | " in it }?.substringBefore(" | ") ?: "sk-${g.field.lowercase()}"
      text = text.substring(0, g.offset) + value + text.substring(g.offset)
    }
    return text
  }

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
