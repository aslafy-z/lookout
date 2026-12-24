package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AdmissionOp
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteApi
import casa.nerds.lookout.kube.WritePart
import casa.nerds.lookout.kube.annotationsPatch
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.lock
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.checkTxt
import casa.nerds.lookout.text.txt
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The changes Lookout asks of CloudNativePG, each as its kubectl plugin makes it. */
object CloudNativePgWrites {

  /** A rolling restart of the Cluster at [path]. */
  data class Restart(val path: String, override val namespace: String, override val name: String) : ModuleWrite {
    override val module
      get() = IntegrationKind.CLOUDNATIVE_PG

    override val movesPods
      get() = true

    override val label
      get() = R.string.write_restart

    override val title
      get() = R.string.write_database_restart_title

    override val effect
      get() = R.string.write_database_restart_effect

    override val admission
      get() = AdmissionOp("UPDATE")

    override suspend fun send(api: WriteApi): Sent = api.patch(path, restart(Instant.now()))
  }

  /** A switchover of the Cluster at [path] from [primary] to [instance], one of [candidates]. */
  data class Promote(val path: String, override val namespace: String, override val name: String, val primary: String, val candidates: List<String>, val instance: String) : ModuleWrite {
    override val module
      get() = IntegrationKind.CLOUDNATIVE_PG

    override val movesPods
      get() = true

    override val label
      get() = R.string.write_promote

    override val title
      get() = R.string.write_promote_title

    override val effect
      get() = R.string.write_promote_effect

    override val parts
      get() = listOf(WritePart.Risk(R.string.write_promote_risk), WritePart.Pick(txt(R.string.write_promote_pick, primary), candidates, instance) { copy(instance = it) })

    // Written to the object's status, which its operator keeps behind the status subresource.
    override val admission
      get() = AdmissionOp("UPDATE", "status")

    override suspend fun send(api: WriteApi): Sent = api.patch("$path/status", promote(api.get(path), instance, Instant.now()))
  }

  /** What a person can do to the Cluster [obj] served at [path], given its state. */
  fun actions(obj: JsonObject, path: String): List<ModuleWrite> {
    val namespace = obj.text("metadata", "namespace") ?: return emptyList()
    val name = obj.text("metadata", "name") ?: return emptyList()
    if (obj.text("metadata", "annotations", "cnpg.io/hibernation") == "on") return emptyList()
    val primary = obj.text("status", "currentPrimary").orEmpty()
    val settled = primary.isNotEmpty() && obj.text("status", "targetPrimary") == primary
    val healthy = (obj.at("status", "instancesStatus", "healthy") as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    // Only a healthy replica can take over, and only while no other change of primary is under way.
    val candidates = if (settled) healthy - primary else emptyList()
    return listOfNotNull(Restart(path, namespace, name), candidates.firstOrNull()?.let { Promote(path, namespace, name, primary, candidates, it) })
  }

  /** What `kubectl cnpg restart` sends: the operator restarts the instances one by one, the primary last. */
  fun restart(now: Instant): String = annotationsPatch("kubectl.kubernetes.io/restartedAt" to now.truncatedTo(ChronoUnit.SECONDS).toString())

  /**
   * What `kubectl cnpg promote` writes to the status of [current], the Cluster as it is now: the
   * operator then switches the primary over to [instance].
   */
  fun promote(current: JsonObject, instance: String, now: Instant): String {
    val primary = current.text("status", "currentPrimary")
    checkTxt(primary != instance) { txt(R.string.write_cnpg_already_primary, instance) }
    checkTxt(current.text("status", "targetPrimary") == primary) { txt(R.string.write_cnpg_primary_changing) }
    return buildJsonObject {
      lock(current)
      putJsonObject("status") {
        put("targetPrimary", instance)
        put("targetPrimaryTimestamp", MICROS.format(now))
        put("phase", "Switchover in progress")
        put("phaseReason", "Switching over to $instance")
      }
    }.toString()
  }

  /** The time format CloudNativePG writes its timestamps in. */
  private val MICROS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSS'Z'").withZone(ZoneOffset.UTC)
}
