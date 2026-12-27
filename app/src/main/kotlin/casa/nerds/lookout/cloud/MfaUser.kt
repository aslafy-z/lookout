package casa.nerds.lookout.cloud

import kotlinx.serialization.Serializable

/** Who an MFA code of AWS speaks for: the user of the access key [keyId], by their device [serial]. */
@Serializable
data class MfaUser(val keyId: String, val serial: String) {
  override fun toString() = "MfaUser(<redacted>)"
}

/** The name of the [cluster] whose MFA code serves another too, null when none does, and when its session ends, in epoch seconds. */
data class MfaGiven(val cluster: String?, val endsAt: Long = 0)
