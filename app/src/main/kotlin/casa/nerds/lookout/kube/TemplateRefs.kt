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

  fun of(spec: JsonObject?, namespace: String): List<Ref> {
    if (spec == null) return emptyList()
    val refs = mutableListOf<Ref>()
    fun add(kind: String, name: String?) {
      if (name.isNullOrEmpty() || (kind == "ConfigMap" && name == ROOT_CA)) return
      Ref(kind, namespace, name).let { if (it !in refs) refs += it }
    }
    spec.list("volumes").forEach { v ->
      add("ConfigMap", v.at("configMap", "name").text())
      add("Secret", v.at("secret", "secretName").text())
      add("PersistentVolumeClaim", v.at("persistentVolumeClaim", "claimName").text())
      (v.at("projected", "sources") as? JsonArray).orEmpty().forEach { s ->
        add("ConfigMap", s.at("configMap", "name").text())
        add("Secret", s.at("secret", "name").text())
      }
    }
    (spec.list("initContainers") + spec.list("containers")).forEach { c ->
      c.list("envFrom").forEach { from ->
        add("ConfigMap", from.at("configMapRef", "name").text())
        add("Secret", from.at("secretRef", "name").text())
      }
      c.list("env").forEach { e ->
        add("ConfigMap", e.at("valueFrom", "configMapKeyRef", "name").text())
        add("Secret", e.at("valueFrom", "secretKeyRef", "name").text())
      }
    }
    spec.list("imagePullSecrets").forEach { add("Secret", it.at("name").text()) }
    return refs
  }

  /** What each pod of [list], a pod list of [namespace], reads, by the name of the pod. */
  fun byPod(list: JsonObject, namespace: String): Map<String, List<Ref>> =
    (list["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.associate { p -> p.at("metadata", "name").text().orEmpty() to of(podSpec(p, "Pod"), namespace) }

  private const val ROOT_CA = "kube-root-ca.crt"

  private fun JsonElement.list(key: String): List<JsonElement> = (at(key) as? JsonArray).orEmpty()

  private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

  private fun JsonElement.at(vararg keys: String): JsonElement? {
    var e: JsonElement? = this
    for (k in keys) e = (e as? JsonObject)?.get(k) ?: return null
    return e
  }
}
