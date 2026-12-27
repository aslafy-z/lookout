package casa.nerds.lookout.kube

import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** What the designed pages read of an object of any kind with conditions: these, its age, the fields every object has. */
internal object Conditions {
  /** An object this young is still being set up: no certificate issued yet, no primary elected yet. */
  val SETUP_GRACE: Duration = Duration.ofMinutes(5)

  /** Whether [obj] is younger than [SETUP_GRACE]. */
  fun settingUp(obj: JsonObject, now: Instant): Boolean = time(obj.at("metadata", "creationTimestamp"))?.let { Duration.between(it, now) < SETUP_GRACE } ?: false

  /** The instant [e] writes; null when it writes none. */
  fun time(e: JsonElement?): Instant? = instant(e.text())

  fun JsonObject.namespace(): String? = at("metadata", "namespace")?.text()

  fun JsonObject.condition(type: String): JsonElement? = list("status", "conditions").firstOrNull { it.at("type")?.text() == type }

  fun JsonElement?.isTrue(): Boolean = this?.at("status")?.text() == "True"

  /** A condition's reason and message, as one line. */
  fun why(condition: JsonElement?): String? = listOfNotNull(condition?.at("reason")?.text(), condition?.at("message")?.text()).filter { it.isNotEmpty() }.joinToString(": ").ifEmpty { null }

  fun JsonElement?.int(key: String): Int? = text(key)?.toIntOrNull()

  fun JsonElement?.long(key: String): Long? = text(key)?.toLongOrNull()
}
