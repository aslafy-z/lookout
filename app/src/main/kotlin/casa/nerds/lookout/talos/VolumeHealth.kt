package casa.nerds.lookout.talos

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import kotlinx.serialization.Serializable

/** What the spec of a VolumeStatus tells of a volume that Talos mounts, for itself or for the pods: its [phase] and, once it failed, why. */
@Serializable
data class VolumeSpec(val phase: String = "", val errorMessage: String = "") {
  val failed: Boolean
    get() = phase == FAILED
}

private const val FAILED = "failed"

/**
 * The volume [name] that Talos could not find, make or unlock, and [why] in its words, since [since].
 * Talos tries again by itself. From 1.15 no container starts on the machine while one it needs is in that state.
 */
@Serializable
data class VolumeFault(val name: String, val why: String, val since: String? = null) {
  fun line(): Txt = if (why.isEmpty()) txt(R.string.fleet_health_volume, name) else txt(R.string.fleet_health_volume_why, name, why)
}
