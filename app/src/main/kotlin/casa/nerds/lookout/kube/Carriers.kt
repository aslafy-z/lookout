package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonObject

/** What a word of a search may name that the index does not hold: the [HOST] an Ingress or a route takes, the [IMAGE] a workload runs. */
enum class Carried { HOST, IMAGE }

/** An object with the hosts it takes, or the images it runs, as its spec has them. */
data class Carrier(val obj: IndexedObject, val values: List<String>)

/** The objects a host name, a URL or an image leads to. */
object Carriers {

  /** The host of [url], or the address: without its scheme, its port and its path. */
  fun bare(@Suppress("UNUSED_PARAMETER") url: String): String = ""

  /** What [word] is written as, with what to look for: a host, an image, or either (`ghcr.io/shop/api`); empty for a word of a name. */
  fun asked(@Suppress("UNUSED_PARAMETER") word: String): Map<Carried, String> = emptyMap()

  /** The Service, and the pod before it, that the name [word] has inside the cluster (`redis.cache.svc.cluster.local`), of [index]. */
  fun local(@Suppress("UNUSED_PARAMETER") word: String, @Suppress("UNUSED_PARAMETER") index: List<IndexedObject>): List<SearchHit> = emptyList()

  /** Each [kind] of [list] that takes hosts, with them. */
  fun hosts(@Suppress("UNUSED_PARAMETER") kind: String, @Suppress("UNUSED_PARAMETER") group: String?, @Suppress("UNUSED_PARAMETER") list: JsonObject): List<Carrier> = emptyList()

  /** Each [kind] of [list] with its images: of the Table view, which prints them, or of the objects whole. */
  fun images(@Suppress("UNUSED_PARAMETER") kind: String, @Suppress("UNUSED_PARAMETER") list: JsonObject): List<Carrier> = emptyList()

  /** Those of [carriers] that take the host [asked], or run the image, each with the one it is found by, the best first. */
  fun find(@Suppress("UNUSED_PARAMETER") carriers: List<Carrier>, @Suppress("UNUSED_PARAMETER") what: Carried, @Suppress("UNUSED_PARAMETER") asked: String): List<SearchHit> = emptyList()

  /** Every object that carries a [what], read now. A kind the credentials may not list is left out while another answers. */
  suspend fun read(@Suppress("UNUSED_PARAMETER") what: Carried, @Suppress("UNUSED_PARAMETER") kube: KubeClient, @Suppress("UNUSED_PARAMETER") versionOf: VersionOf): List<Carrier> = emptyList()
}
