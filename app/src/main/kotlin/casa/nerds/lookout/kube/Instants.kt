package casa.nerds.lookout.kube

import java.time.Instant

/** The instant [text] writes, as the Kubernetes API does (RFC 3339); null when it writes none. */
internal fun instant(text: String?): Instant? = text?.let { runCatching { Instant.parse(it) }.getOrNull() }
