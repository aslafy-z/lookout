package casa.nerds.lookout.demo

import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * The demo with a busy Argo CD app, for the pictures and walks of an app's page: what [DemoApi]
 * answers once the app is started with the `demo_busy` extra. The app [APP] manages the
 * top-level objects of the monitoring and logging namespaces and the roles, bindings and
 * ConfigMaps of kube-system, and the metrics store's Service (47 resources), Argo CD cannot compare it (a long ComparisonError),
 * its last sync failed on a Deployment and on a PreSync hook, a few resources are out of sync,
 * missing or to prune, and the Helm-installed objects of its namespace are the orphans Argo CD
 * warns about. Everything else of the demo stays as captured.
 */
internal object DemoBusy {
  const val APP = "monitoring"
  private const val HOME = "monitoring"
  private val NAMESPACES = setOf("monitoring", "logging", "kube-system")
  private val SKIPPED = setOf("pods", "events", "endpoints", "endpointslices", "replicasets", "jobs", "controllerrevisions", "leases")

  /** Objects of [HOME] left out of the app: what Helm installed, and two leftovers. They are its orphans. */
  private val LEFT = setOf("uptime-kuma", "grafana-datasources", "vmsingle-scrape", "grafana-admin", "sh.helm.release.v1.uptime-kuma.v1", "sh.helm.release.v1.uptime-kuma.v2")

  fun list(key: String, objects: List<JsonObject>, data: DemoData): List<JsonObject> =
    if (key != "argoproj.io/v1alpha1/applications") objects else objects.map { if (name(it) == APP && namespace(it) == "argocd") busy(it, data) else it }

  private data class Res(val group: String, val kind: String, val namespace: String, val name: String, val workload: JsonObject?)

  private fun managed(data: DemoData): List<Res> =
    data.listKeys
      .sorted()
      .filter { it.substringAfterLast('/') !in SKIPPED }
      .flatMap { key ->
        val parts = key.split('/')
        val group = if (parts.size == 2) "" else parts[0]
        data.list(key).orEmpty().mapNotNull { o ->
          val meta = o["metadata"] as? JsonObject ?: return@mapNotNull null
          val ns = meta.str("namespace") ?: return@mapNotNull null
          val n = meta.str("name") ?: return@mapNotNull null
          if (ns !in NAMESPACES || meta["ownerReferences"] != null) return@mapNotNull null
          if (n == "kube-root-ca.crt" || n == "default" || n in LEFT) return@mapNotNull null
          // kube-system keeps only its roles, their bindings and its ConfigMaps.
          if (ns == "kube-system" && parts.last() !in setOf("roles", "rolebindings", "configmaps")) return@mapNotNull null
          Res(group, o.str("kind") ?: return@mapNotNull null, ns, n, o.takeIf { parts.last() in setOf("deployments", "daemonsets", "statefulsets") })
        }
      }

  /** How many objects of [HOME] are top-level and no resource of the app, as Argo CD counts its orphans. */
  private fun orphans(data: DemoData, kept: Set<Triple<String, String, String>>): Int =
    data.listKeys
      .filter { it.substringAfterLast('/') !in SKIPPED }
      .sumOf { key ->
        data.list(key).orEmpty().count { o ->
          val meta = o["metadata"] as? JsonObject
          val n = meta?.str("name")
          meta?.str("namespace") == HOME && meta["ownerReferences"] == null && n != "kube-root-ca.crt" && n != "default" && Triple(o.str("kind"), HOME, n) !in kept
        }
      }

  private fun busy(app: JsonObject, data: DemoData): JsonObject {
    val at = data.capturedAt
    // The metrics store's Service ([DemoMetrics]) is the app's too: it deploys VictoriaMetrics.
    val res = managed(data) + Res("", "Service", DemoMetrics.NAMESPACE, DemoMetrics.NAME, null)
    val kept = res.mapTo(HashSet()) { Triple(it.kind, it.namespace, it.name) }
    val pruned = res.firstOrNull { it.namespace == "kube-system" && it.kind == "ConfigMap" }
    val resources = buildJsonArray {
      res.forEach { r ->
        add(
          buildJsonObject {
            put("group", r.group)
            put("kind", r.kind)
            put("namespace", r.namespace)
            put("name", r.name)
            when {
              r.kind == "Deployment" && r.name == "grafana" -> {
                put("status", "OutOfSync")
                put("health", buildJsonObject { put("status", "Degraded"); put("message", "Deployment \"grafana\" exceeded its progress deadline") })
              }
              r.kind == "Deployment" && r.name == "vmagent-homelab" -> {
                put("status", "Synced")
                put("health", buildJsonObject { put("status", "Progressing"); put("message", "Waiting for rollout to finish: 1 old replicas are pending termination...") })
              }
              r.kind == "VMRule" && r.name == "kubernetes-apps" -> put("status", "OutOfSync")
              r == pruned -> {
                put("status", "OutOfSync")
                put("requiresPruning", true)
              }
              else -> {
                put("status", "Synced")
                if (r.kind in setOf("Deployment", "DaemonSet", "StatefulSet", "Service", "PersistentVolumeClaim")) put("health", buildJsonObject { put("status", "Healthy") })
              }
            }
          }
        )
      }
      add(
        buildJsonObject {
          put("kind", "ConfigMap")
          put("namespace", HOME)
          put("name", "grafana-dashboards")
          put("status", "OutOfSync")
          put("health", buildJsonObject { put("status", "Missing") })
        }
      )
    }
    val results = buildJsonArray {
      res.filter { it != pruned }.forEach { r ->
        add(
          buildJsonObject {
            put("group", r.group)
            put("kind", r.kind)
            put("namespace", r.namespace)
            put("name", r.name)
            put("syncPhase", "Sync")
            if (r.kind == "Deployment" && r.name == "grafana") {
              put("status", "SyncFailed")
              put("message", GRAFANA_INVALID)
            } else {
              put("status", "Synced")
              put("message", if (r.kind == "Deployment") "deployment.apps/${r.name} configured" else "unchanged")
            }
          }
        )
      }
      add(
        buildJsonObject {
          put("group", "batch")
          put("kind", "Job")
          put("namespace", HOME)
          put("name", "monitoring-crds-upgrade")
          put("hookType", "PreSync")
          put("hookPhase", "Failed")
          put("syncPhase", "PreSync")
          put("message", "Job has reached the specified backoff limit")
        }
      )
    }
    val images =
      res.mapNotNull { it.workload }.flatMap { w ->
        (((w["spec"] as? JsonObject)?.get("template") as? JsonObject)?.get("spec") as? JsonObject)?.let { spec -> (spec["containers"] as? JsonArray).orEmpty() + (spec["initContainers"] as? JsonArray).orEmpty() }.orEmpty().mapNotNull { (it as? JsonObject)?.str("image") }
      }.distinct().sorted()
    val status = (app["status"] as? JsonObject).orEmpty()
    val sources = (app["spec"] as? JsonObject)?.get("sources")
    val busyStatus =
      status +
        mapOf(
          "sync" to buildJsonObject { put("status", "Unknown"); sources?.let { put("revisions", buildJsonArray { add(JsonPrimitive("0.63.2")); add(JsonPrimitive("9c1e44d0b7aa21f3e8d6c0b2a4f1e3d5c7b9a0e2")) }) } },
          "health" to buildJsonObject { put("status", "Degraded") },
          "resources" to resources,
          "summary" to buildJsonObject { put("images", JsonArray(images.map(::JsonPrimitive))) },
          "conditions" to
            buildJsonArray {
              add(condition("ComparisonError", COMPARISON, at.minus(Duration.ofMinutes(6))))
              add(condition("OrphanedResourceWarning", "Application has ${orphans(data, kept)} orphaned resources", at.minus(Duration.ofHours(3))))
            },
          "operationState" to
            buildJsonObject {
              put("phase", "Failed")
              put("message", "one or more synchronization tasks completed unsuccessfully, reason: $GRAFANA_INVALID")
              put("startedAt", at.minus(Duration.ofMinutes(14)).toString())
              put("finishedAt", at.minus(Duration.ofMinutes(13)).toString())
              put("syncResult", buildJsonObject { put("resources", results); put("revisions", buildJsonArray { add(JsonPrimitive("0.63.2")); add(JsonPrimitive("9c1e44d0b7aa21f3e8d6c0b2a4f1e3d5c7b9a0e2")) }) })
            },
        )
    return JsonObject(app + ("status" to JsonObject(busyStatus)))
  }

  private fun condition(type: String, message: String, at: Instant): JsonObject = buildJsonObject {
    put("type", type)
    put("message", message)
    put("lastTransitionTime", at.toString())
  }

  private const val GRAFANA_INVALID =
    "Deployment.apps \"grafana\" is invalid: spec.template.spec.containers[0].resources.requests: Invalid value: \"750m\": must be less than or equal to cpu limit of 500m"

  private const val COMPARISON =
    "Failed to load target state: failed to generate manifest for source 1 of 2: rpc error: code = Unknown desc = Manifest generation error (cached): `helm template . --name-template monitoring --namespace monitoring --kube-version 1.34 --values /tmp/9d2c/apps/monitoring/values.yaml --api-versions admissionregistration.k8s.io/v1 --api-versions apps/v1 --include-crds` failed exit status 1: Error: template: victoria-metrics-k8s-stack/charts/grafana/templates/configmap-dashboard-provider.yaml:14:22: executing \"victoria-metrics-k8s-stack/charts/grafana/templates/configmap-dashboard-provider.yaml\" at <.Values.sidecar.dashboards.label>: nil pointer evaluating interface {}.label"

  private fun name(o: JsonObject): String? = (o["metadata"] as? JsonObject)?.str("name")

  private fun namespace(o: JsonObject): String? = (o["metadata"] as? JsonObject)?.str("namespace")

  private fun JsonObject.str(field: String): String? = (this[field] as? JsonPrimitive)?.contentOrNull
}
