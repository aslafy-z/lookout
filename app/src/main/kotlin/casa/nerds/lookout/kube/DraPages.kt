package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonObject

/** The pages of the objects of Dynamic Resource Allocation ([Dra]): a ResourceClaim and a ResourceSlice. */
object DraPages {
  @Suppress("UNUSED_PARAMETER")
  fun claim(obj: JsonObject): KindPage = KindPage()

  @Suppress("UNUSED_PARAMETER")
  fun slice(obj: JsonObject): KindPage = KindPage()
}
