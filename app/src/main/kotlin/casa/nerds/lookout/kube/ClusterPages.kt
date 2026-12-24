package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonObject

/** The pages of the kinds that set what a cluster allows: its quotas and limit ranges, its storage classes, its roles and their bindings. */
object ClusterPages {
  /** The page of [obj], of [kind] in [group]; null for a kind that has none here. */
  fun of(group: String, kind: String, obj: JsonObject): KindPage? = null
}
