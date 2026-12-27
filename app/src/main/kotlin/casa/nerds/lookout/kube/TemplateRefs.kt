package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The ConfigMaps, Secrets and claims a pod spec reads: its volumes (projected ones included), the
 * env and envFrom of its init and app containers, and its image pull secrets. Each once, in that
 * order. The CA bundle every service account token volume mounts is left out.
 */
object TemplateRefs {

  /** The pod spec of [obj]: the Pod's own, a workload's or Job's template, a CronJob's job template. */
  fun podSpec(obj: JsonObject, kind: String): JsonObject? =
    when (kind) {
      "Pod" -> obj.at("spec")
      "CronJob" -> obj.at("spec", "jobTemplate", "spec", "template", "spec")
      else -> obj.at("spec", "template", "spec")
    } as? JsonObject

  /** The labels the workload [obj] writes on its pods, a CronJob's on those of its Jobs; what its controller adds on top (a Job's own name) is not told. */
  fun podLabels(obj: JsonObject, kind: String): Map<String, String> {
    val template = if (kind == "CronJob") obj.at("spec", "jobTemplate", "spec", "template") else obj.at("spec", "template")
    return (template?.at("metadata", "labels") as? JsonObject)?.mapValues { (_, v) -> v.text().orEmpty() }.orEmpty()
  }

  /** Whether the workload [obj] creates pods now, or at its next run: not one scaled to 0, a CronJob suspended, nor a Job suspended or ended. */
  fun createsPods(obj: JsonObject, kind: String): Boolean =
    when (kind) {
      "Job" -> obj.at("spec", "suspend") != JsonPrimitive(true) && (obj.at("status", "conditions") as? JsonArray).orEmpty().none { c -> c.at("type")?.text() in setOf("Complete", "Failed") && c.at("status")?.text() == "True" }
      "CronJob" -> obj.at("spec", "suspend") != JsonPrimitive(true)
      else -> obj.at("spec", "replicas") != JsonPrimitive(0)
    }

  fun of(spec: JsonObject?, namespace: String): List<Ref> = refs(spec, namespace, needed = false)

  /** Those of [of] without which a pod of [spec] does not start: not one marked optional, nor a pull secret, as the image may be on the node or public. */
  fun needed(spec: JsonObject?, namespace: String): List<Ref> = refs(spec, namespace, needed = true)

  private fun refs(spec: JsonObject?, namespace: String, needed: Boolean): List<Ref> {
    if (spec == null) return emptyList()
    val refs = mutableListOf<Ref>()
    fun add(kind: String, source: JsonElement?, field: String = "name") {
      val name = source?.at(field).text()
      if (name.isNullOrEmpty() || (kind == "ConfigMap" && name == ROOT_CA) || (needed && source?.at("optional") == JsonPrimitive(true))) return
      Ref(kind, namespace, name).let { if (it !in refs) refs += it }
    }
    spec.list("volumes").forEach { v ->
      add("ConfigMap", v.at("configMap"))
      add("Secret", v.at("secret"), "secretName")
      add("PersistentVolumeClaim", v.at("persistentVolumeClaim"), "claimName")
      (v.at("projected", "sources") as? JsonArray).orEmpty().forEach { s ->
        add("ConfigMap", s.at("configMap"))
        add("Secret", s.at("secret"))
      }
    }
    (spec.list("initContainers") + spec.list("containers")).forEach { c ->
      c.list("envFrom").forEach { from ->
        add("ConfigMap", from.at("configMapRef"))
        add("Secret", from.at("secretRef"))
      }
      c.list("env").forEach { e ->
        add("ConfigMap", e.at("valueFrom", "configMapKeyRef"))
        add("Secret", e.at("valueFrom", "secretKeyRef"))
      }
    }
    if (!needed) spec.list("imagePullSecrets").forEach { add("Secret", it) }
    return refs
  }

  /** Whether the [volume] of a pod spec, a projected one included, holds the ConfigMap or the Secret [ref]. */
  fun volumeReads(volume: JsonElement, ref: Ref): Boolean {
    val name = if (ref.kind == "ConfigMap") volume.at("configMap", "name") else volume.at("secret", "secretName")
    return name.text() == ref.name || volume.list("projected", "sources").any { it.at(if (ref.kind == "ConfigMap") "configMap" else "secret", "name").text() == ref.name }
  }

  /** Whether the [container] of a pod spec takes a variable, or all of them, from the ConfigMap or the Secret [ref]. */
  fun environmentReads(container: JsonElement, ref: Ref): Boolean {
    val (all, one) = if (ref.kind == "ConfigMap") "configMapRef" to "configMapKeyRef" else "secretRef" to "secretKeyRef"
    return container.list("envFrom").any { it.at(all, "name").text() == ref.name } || container.list("env").any { it.at("valueFrom", one, "name").text() == ref.name }
  }

  /** The ServiceAccount the pods of [spec] run as; null for the default one of their namespace. */
  fun account(spec: JsonObject?): String? = spec?.at("serviceAccountName").text()?.takeIf { it.isNotEmpty() && it != DEFAULT_ACCOUNT }

  /** The classes the pods of [spec] name, objects of the cluster: the one of their priority, then the one of their runtime. */
  fun classes(spec: JsonObject?): List<Ref> =
    listOf(Triple("priorityClassName", "PriorityClass", "scheduling.k8s.io"), Triple("runtimeClassName", "RuntimeClass", "node.k8s.io")).mapNotNull { (field, kind, group) ->
      spec?.at(field).text()?.ifEmpty { null }?.let { Ref(kind, null, it, group) }
    }

  /** What each pod of [list], a pod list of [namespace], reads, by the name of the pod. */
  fun byPod(list: JsonObject, namespace: String): Map<String, List<Ref>> =
    (list["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.associate { p -> p.at("metadata", "name").text().orEmpty() to of(podSpec(p, "Pod"), namespace) }

  /** The ServiceAccount of a pod that names none. */
  const val DEFAULT_ACCOUNT = "default"

  /** The certificate authority of the cluster, which every pod mounts. */
  const val ROOT_CA = "kube-root-ca.crt"

  private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
}
