package casa.nerds.lookout.talos

import java.util.Locale

/** How the ids and the numbers of a Talos resource read to a person. */
object TalosValues {
  /**
   * Where the spec of a type names its resource, for the types whose id is a key or a number:
   * a KubeSpan peer goes by its WireGuard public key, an affiliate by its node id, an extension
   * by its rank. The first field that holds something is the name.
   */
  private val NAMED_BY: Map<String, List<List<String>>> =
    mapOf(
      "kubespanpeerstatuses.kubespan.talos.dev" to listOf(listOf("label"), listOf("endpoint")),
      "kubespanpeerspecs.kubespan.talos.dev" to listOf(listOf("label"), listOf("address")),
      "kubespanendpoints.kubespan.talos.dev" to listOf(listOf("endpoint")),
      "affiliates.cluster.talos.dev" to listOf(listOf("hostname"), listOf("nodename")),
      "extensionstatuses.runtime.talos.dev" to listOf(listOf("metadata", "name")),
    )

  /** The fields that name a resource of any other type, tried when its id tells nothing. */
  private val NAMES = listOf(listOf("label"), listOf("hostname"), listOf("nodename"), listOf("name"), listOf("metadata", "name"), listOf("endpoint"), listOf("address"))

  private val KEY = Regex("[A-Za-z0-9+/=]{32,}")
  private val HEX = Regex("[0-9a-fA-F]{32,}")

  /** Whether [id] is a number or a key (base64 or hex of 32 characters or more): nothing a person reads. */
  fun opaque(id: String): Boolean =
    id.isNotEmpty() && (id.all(Char::isDigit) || HEX.matches(id) || (KEY.matches(id) && id.any(Char::isUpperCase) && id.any(Char::isLowerCase) && id.any(Char::isDigit)))

  /**
   * What to call [resource] in place of its id: what its spec names it by, for the types known
   * to go by a key or a number and for any resource whose id is [opaque]. Null when the id is
   * the name, or when the spec names nothing.
   */
  fun title(type: TalosType, resource: CosiResource): String? {
    val paths = NAMED_BY[type.type.lowercase()] ?: if (opaque(resource.id)) NAMES else return null
    val spec = resource.specTree()
    return paths.firstNotNullOfOrNull { path -> spec.valueAt(path)?.takeIf { it.isNotBlank() && it != resource.id } }
  }

  /** Whether the field [key] counts bytes: `receiveBytes`, `rx_bytes`, or the `size` of a disk or a volume. */
  fun countsBytes(key: String): Boolean = key.equals("size", ignoreCase = true) || key.endsWith("bytes", ignoreCase = true)

  /** [value] of the field [key] as a size, when the field counts bytes and holds a whole number; null otherwise. */
  fun size(key: String, value: String): String? = if (countsBytes(key)) value.toLongOrNull()?.takeIf { it >= 0 }?.let(::bytes) else null

  /** A count of bytes in binary units: `512 B`, `117 KiB`, `1.2 GiB`. */
  fun bytes(n: Long): String =
    when {
      n >= TIB -> "%.1f TiB".format(Locale.ROOT, n / TIB)
      n >= GIB -> "%.1f GiB".format(Locale.ROOT, n / GIB)
      n >= MIB -> "%.1f MiB".format(Locale.ROOT, n / MIB)
      n >= KIB -> "%.0f KiB".format(Locale.ROOT, n / KIB)
      else -> "$n B"
    }

  private const val KIB = 1024.0
  private const val MIB = KIB * 1024
  private const val GIB = MIB * 1024
  private const val TIB = GIB * 1024
}
