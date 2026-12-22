package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.ObjectFacts
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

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

  private const val COMPOSITE = "crossplane.io/composite"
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

  /** Whether [wrapper] puts back what it holds: its policies let it update it, as they do by default. */
  fun reverts(wrapper: JsonObject): Boolean = (wrapper.at("spec", "managementPolicies") as? JsonArray)?.mapNotNull { it.text() }?.let { "*" in it || "Update" in it } ?: true
}

private fun JsonElement.at(vararg keys: String): JsonElement? = keys.fold(this as JsonElement?) { at, key -> (at as? JsonObject)?.get(key) }

private fun JsonElement.text(): String? = (this as? JsonPrimitive)?.contentOrNull
