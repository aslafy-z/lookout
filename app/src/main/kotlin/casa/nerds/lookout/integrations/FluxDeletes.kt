package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.ModuleDelete
import kotlinx.serialization.json.JsonObject

/** What goes with a Kustomization or a HelmRelease of Flux. */
internal object FluxDeletes {
  /** What goes with [obj], a Kustomization or a HelmRelease. */
  @Suppress("UNUSED_PARAMETER") fun of(obj: JsonObject): ModuleDelete = ModuleDelete()
}
