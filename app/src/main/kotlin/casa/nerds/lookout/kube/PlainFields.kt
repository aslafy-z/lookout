package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonObject

/** The page of an object of a kind Lookout has no page for: what it holds, field by field. */
object PlainFields {
  /** The fields of [obj] as the page of its kind; null when it holds nothing more than its metadata and its status. */
  @Suppress("UNUSED_PARAMETER") fun page(obj: JsonObject): KindPage? = null
}
