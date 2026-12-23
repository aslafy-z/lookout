package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.navigation.ObjectKey
import kotlinx.serialization.json.JsonObject

/** An object as a module looks for its marks on it ([IntegrationModule.owner]). */
class MarkedObject(
  val raw: JsonObject,
  val kind: String,
  val namespace: String?,
  val name: String,
  val labels: Map<String, String>,
  val annotations: Map<String, String>,
)

/** What a module may read to tell the owner of an object. */
interface OwnerReads {
  val kube: KubeClient
  val versionOf: VersionOf

  /** Whether an integration of [kind] is in use, so that its screens open. */
  fun on(kind: IntegrationKind): Boolean

  /** The [kind] of [group] as the cluster serves it, null when it does not. */
  suspend fun typeOf(kind: String, group: String): ResourceType?

  /** The page of [owner], which owns the object. */
  suspend fun pageOf(owner: ObjectFacts.Owner): ObjectKey
}
