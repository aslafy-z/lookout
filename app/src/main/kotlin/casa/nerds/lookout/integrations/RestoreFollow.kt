package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.WriteEnd
import casa.nerds.lookout.kube.WriteFollow
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.Txt
import kotlinx.serialization.json.JsonObject

/** How a restore goes, read on the Restore it made: its controller has it once its phase is past [waiting]; [way] says how far it is, [end] how it ended. */
internal class RestoreFollow(override val going: Txt, override val late: Txt, private val waiting: String, private val way: (JsonObject) -> Txt, private val end: (JsonObject) -> WriteEnd?) : WriteFollow {
  override fun taken(obj: JsonObject) = obj.text("status", "phase").let { !it.isNullOrEmpty() && it != waiting }

  // One that nobody took yet has nothing more to say than that it was created.
  override fun on(obj: JsonObject) = if (taken(obj)) way(obj) else null

  override fun ended(obj: JsonObject) = end(obj)
}
