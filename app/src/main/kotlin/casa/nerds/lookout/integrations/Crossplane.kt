package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.Managed
import casa.nerds.lookout.kube.ManagedFilter
import casa.nerds.lookout.kube.ManagedRow
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.RowHealth
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.putJsonObject

/**
 * Who made an object through Crossplane, whatever kinds the cluster composes. A composition makes
 * an object itself, marked with its label and controlled by the composite, or through an Object
 * of the Kubernetes provider, which leaves no owner on what it applies: only the name of its
 * field manager, `provider-kubernetes/<Object>`, tells which one it was.
 */
object Crossplane {
  /** The groups of the provider's Object: in a namespace since Crossplane 2, of the whole cluster before. */
  const val OBJECTS = "kubernetes.m.crossplane.io"
  const val CLUSTER_OBJECTS = "kubernetes.crossplane.io"
  const val OBJECT = "Object"

  /** The groups of the Helm provider's Release, as those of the Object. */
  const val RELEASES = "helm.m.crossplane.io"
  const val CLUSTER_RELEASES = "helm.crossplane.io"

  /** The label a composition puts on what it makes. */
  const val COMPOSITE = "crossplane.io/composite"
  /** Set to "true" by a person, it tells Crossplane to leave an object alone. */
  const val PAUSED = "crossplane.io/paused"
  private const val MANAGER = "provider-kubernetes/"

  /** The composite that made [obj]: its controller, when a composition labelled it. */
  fun composite(obj: JsonObject): ObjectFacts.Owner? = if (obj.at("metadata", "labels", COMPOSITE) == null) null else ObjectFacts.controller(obj)

  /** The name of the Object that applied [obj], from who wrote its fields. */
  fun objectOf(obj: JsonObject): String? =
    (obj.at("metadata", "managedFields") as? JsonArray).orEmpty().firstNotNullOfOrNull { entry ->
      val manager = (entry as? JsonObject)?.at("manager")?.text() ?: return@firstNotNullOfOrNull null
      manager.takeIf { it.startsWith(MANAGER) }?.removePrefix(MANAGER)?.takeIf { it.isNotEmpty() }
    }

  /** Whether [wrapper], an Object, holds the [kind] named [name]: one made again under the same name may hold another. */
  fun holds(wrapper: JsonObject, kind: String, name: String): Boolean {
    val manifest = wrapper.at("spec", "forProvider", "manifest")
    return manifest?.at("kind")?.text() == kind && manifest.at("metadata", "name")?.text() == name
  }

  /** The object [wrapper], an Object, holds; null for any other managed resource. */
  fun held(wrapper: JsonObject): Ref? {
    if (wrapper.at("kind")?.text() != OBJECT) return null
    val manifest = wrapper.at("spec", "forProvider", "manifest") ?: return null
    return Ref(
      manifest.at("kind")?.text() ?: return null,
      manifest.at("metadata", "namespace")?.text(),
      // Without a name of its own the object takes the wrapper's.
      manifest.at("metadata", "name")?.text() ?: wrapper.at("metadata", "name")?.text() ?: return null,
      groupOf(manifest.at("apiVersion")?.text()),
    )
  }

  /** The paths of the values of the Secret [wrapper], an Object, writes, as it asks for it and as its status last saw it; empty when it holds no Secret. */
  fun secretFields(wrapper: JsonObject): List<List<String>> =
    listOf(listOf("spec", "forProvider", "manifest"), listOf("status", "atProvider", "manifest"))
      .mapNotNull { path -> (wrapper.at(*path.toTypedArray()) as? JsonObject)?.takeIf { it.at("kind")?.text() == "Secret" }?.let { path to it } }
      .flatMap { (path, secret) -> listOf("data", "stringData").flatMap { field -> (secret.at(field) as? JsonObject)?.keys.orEmpty().map { path + field + it } } }

  /** Whether [obj] is a composite, whatever its kind: Crossplane 2 keeps its fields under `spec.crossplane`, before they were in the spec itself. */
  fun isComposite(obj: JsonObject): Boolean = obj.at("spec", "crossplane") is JsonObject || (obj.at("spec", "compositionRef") is JsonObject && obj.at("spec", "resourceRefs") is JsonArray)

  /** Whether [obj] is a claim, which asks for a composite from a namespace (before Crossplane 2). */
  fun isClaim(obj: JsonObject): Boolean = obj.at("spec", "compositionRef") is JsonObject && obj.at("spec", "resourceRef") is JsonObject

  /** Whether [obj] is a resource a provider manages. */
  fun isManaged(obj: JsonObject): Boolean = obj.at("spec", "forProvider") is JsonObject && obj.at("spec", "providerConfigRef") is JsonObject

  /**
   * [obj] with its name and its state alone, which is all Now tells of it: a managed resource
   * holds what it was asked to make, the values of a Secret among them.
   */
  fun stateOf(obj: JsonObject): JsonObject = buildJsonObject {
    putJsonObject("metadata") {
      for (key in listOf("name", "namespace", "creationTimestamp")) obj.at("metadata", key)?.let { put(key, it) }
      obj.at("metadata", "annotations", PAUSED)?.let { paused -> putJsonObject("annotations") { put(PAUSED, paused) } }
    }
    obj.at("status", "conditions")?.let { conditions -> putJsonObject("status") { put("conditions", conditions) } }
  }

  /** Whether a person told Crossplane to leave [obj] alone. */
  fun paused(obj: JsonObject): Boolean = obj.at("metadata", "annotations", PAUSED)?.text() == "true"

  /** What the composite [obj] is made of, in the order its composition gives. */
  fun parts(obj: JsonObject): List<Ref> {
    val refs = (obj.at("spec", "crossplane", "resourceRefs") ?: obj.at("spec", "resourceRefs")) as? JsonArray
    return refs.orEmpty().mapNotNull { r -> Ref(r.at("kind")?.text() ?: return@mapNotNull null, r.at("namespace")?.text(), r.at("name")?.text()?.ifEmpty { null } ?: return@mapNotNull null, groupOf(r.at("apiVersion")?.text())) }
  }

  /**
   * The kind of the composites the definition [xrd] makes, at the version it is referenced at.
   * They are in a namespace by default since Crossplane 2, whose definitions tell their scope,
   * and of the whole cluster before.
   */
  fun type(xrd: JsonObject): ResourceType? {
    val spec = xrd.at("spec") ?: return null
    val versions = (spec.at("versions") as? JsonArray).orEmpty().filter { it.at("served")?.text() != "false" }
    val version = (versions.firstOrNull { it.at("referenceable")?.text() == "true" } ?: versions.firstOrNull())?.at("name")?.text() ?: return null
    return ResourceType(spec.at("names", "kind")?.text() ?: return null, spec.at("group")?.text() ?: return null, version, spec.at("names", "plural")?.text() ?: return null, spec.at("scope")?.text() == "Namespaced")
  }

  /** A part of a composite as read: the object, null when it is not in the cluster, or the [failure] that kept it from being read. */
  class Part(val ref: Ref, val obj: JsonObject?, val failure: Txt? = null)

  /**
   * The parts of a composite as the rows of its Resources tab. An Object shows as what it holds,
   * whose page a tap opens; while it could not apply it, its own page opens, which says why. Of
   * the objects of Kubernetes made without a provider, only a pod has a state here, its own.
   */
  fun managed(parts: List<Part>, keyOf: (Ref) -> ObjectKey?, now: Instant): Managed =
    Managed(
      Managed.sorted(
        parts.map { part ->
          if (part.obj != null && part.ref.kind == "Pod" && part.ref.group.isNullOrEmpty()) return@map Managed.pod(KubeClient.json.decodeFromJsonElement(KubePod.serializer(), part.obj), keyOf(part.ref), now)
          val state = part.obj?.let { CrossplanePages.state(it, now) }
          val held = part.obj?.let(::held)
          val health =
            when {
              part.failure != null -> RowHealth.WARN
              part.obj == null -> RowHealth.FAIL
              else -> RowHealth.of(state?.health)
            }
          val shown = held ?: part.ref
          val states =
            when {
              part.failure != null -> emptyList()
              part.obj == null -> listOf(txt(R.string.managed_missing))
              state != null && health != RowHealth.OK -> listOf(state.headline)
              else -> emptyList()
            }
          ManagedRow(
            shown.group.orEmpty(),
            shown.kind,
            shown.namespace,
            shown.name,
            health,
            states,
            part.failure ?: state?.problem,
            if (health == RowHealth.FAIL || health == RowHealth.WARN) setOf(ManagedFilter.LOOK) else emptySet(),
            keyOf(if (health == RowHealth.OK) shown else part.ref),
          )
        }
      ),
      raw("Crossplane"),
    )

  private fun groupOf(apiVersion: String?): String? = apiVersion?.takeIf { '/' in it }?.substringBefore('/')

  /** Whether [wrapper] puts back what it holds: its policies let it update it, as they do by default. */
  fun reverts(wrapper: JsonObject): Boolean = (wrapper.at("spec", "managementPolicies") as? JsonArray)?.mapNotNull { it.text() }?.let { "*" in it || "Update" in it } ?: true
}
