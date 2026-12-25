package casa.nerds.lookout.kube

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** What a word of a search may name that the index does not hold: the [HOST] an Ingress or a route takes, the [IMAGE] a workload runs, or a pod where no workload tells it ([POD_IMAGE], read by [ImagePods]). */
enum class Carried { HOST, IMAGE, POD_IMAGE }

/** An object with the hosts it takes, or the images it runs, as its spec has them. */
data class Carrier(val obj: IndexedObject, val values: List<String>)

/** What carries a host or an image as far as it is read: [unread] pods are left for the next read. */
data class CarriedList(val carriers: List<Carrier>, val unread: Int = 0)

/** The objects a host name, a URL or an image leads to. */
object Carriers {

  /** The host of [url], or the address: without its scheme, its port and its path. */
  fun bare(url: String): String {
    val authority = url.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
    // An IPv6 address stands between brackets, as its colons are no port.
    val host = if (authority.startsWith("[")) authority.drop(1).substringBefore(']') else authority.substringBefore(':')
    return host.trim('.').lowercase()
  }

  /** What [word] is written as, with what to look for: a host, an image, or either (`ghcr.io/shop/api`); empty for a word of a name. */
  fun asked(word: String): Map<Carried, String> {
    if (word.none(Char::isLetter) || word.any(Char::isWhitespace)) return emptyMap()
    val host = bare(word)
    if (host.endsWith(".svc") || host.endsWith(".svc.cluster.local")) return emptyMap()
    val image = "://" !in word && ('/' in word || (':' in word && '.' !in word.substringBefore(':')))
    return buildMap {
      if (HOST.matches(host) && host.substringAfterLast('.').any(Char::isLetter)) put(Carried.HOST, host)
      if (image) {
        put(Carried.IMAGE, word)
        put(Carried.POD_IMAGE, word)
      }
    }
  }

  /** The Service, and the pod before it, that the name [word] has inside the cluster (`redis.cache.svc.cluster.local`), of [index]. */
  fun local(word: String, index: List<IndexedObject>): List<SearchHit> {
    val labels = bare(word).split('.')
    val at = labels.indexOf("svc")
    if (at !in 2..3) return emptyList()
    val pod = labels.first().takeIf { at == 3 }
    return index
      .filter { it.namespace == labels[at - 1] && (it.kind == "Service" && it.name == labels[at - 2] || it.kind == "Pod" && it.name == pod) }
      .sortedBy { it.kind }
      .map { SearchHit(it, EXACT, listOf(it.name.indices)) }
  }

  /** Each [kind] of [list] that takes hosts, with them. */
  fun hosts(kind: String, group: String?, list: JsonObject): List<Carrier> =
    list.list("items").mapNotNull { o -> carrier(kind, group, o, if (kind == INGRESS) o.list("spec", "rules").mapNotNull { it.text("host") } else o.list("spec", "hostnames").mapNotNull { it.text() }) }

  /** Each [kind] of [list] with its images: of the Table view, which prints them, or of the objects whole. */
  fun images(kind: String, list: JsonObject): List<Carrier> {
    if (list.at("columnDefinitions") == null) return list.list("items").mapNotNull { carrier(kind, null, it, imagesOf(kind, it)) }
    val column = list.list("columnDefinitions").indexOfFirst { it.text("name") == "Images" }
    return list.list("rows").mapNotNull { row -> carrier(kind, null, row.at("object"), row.list("cells").getOrNull(column).text().orEmpty().split(',')) }
  }

  private fun imagesOf(kind: String, obj: JsonElement): List<String> {
    val spec = if (kind == "CronJob") obj.at("spec", "jobTemplate", "spec") else obj.at("spec")
    return spec.list("template", "spec", "containers").mapNotNull { it.text("image") }
  }

  private fun carrier(kind: String, group: String?, obj: JsonElement?, values: List<String>): Carrier? {
    val name = obj.text("metadata", "name") ?: return null
    val held = values.filter { it.isNotEmpty() }.ifEmpty { return null }
    val labels = (obj.at("metadata", "labels") as? JsonObject).orEmpty().mapValues { it.value.text().orEmpty() }
    return Carrier(IndexedObject(kind, obj.text("metadata", "namespace"), name, labels, group = group), held)
  }

  /** Those of [carriers] that take the host [asked], or run the image, each with the one it is found by, the best first. */
  fun find(carriers: List<Carrier>, what: Carried, asked: String): List<SearchHit> =
    carriers
      .mapNotNull { c ->
        val best = c.values.map { it to if (what == Carried.HOST) takes(c.obj.kind, it.lowercase(), asked) else runs(plain(it), plain(asked)) }.maxByOrNull { it.second }
        best?.takeIf { it.second > 0 }?.let { (value, score) -> SearchHit(c.obj, score, via = value) }
      }
      .sortedWith(compareByDescending<SearchHit> { it.score }.thenBy { it.obj.namespace.orEmpty() }.thenBy { it.obj.name })

  /** The one of [carriers] that serves the host [asked], by its name before a wildcard, which its `via` is then; null when none does. */
  fun serving(carriers: List<Carrier>, asked: String): SearchHit? = find(carriers, Carried.HOST, asked).firstOrNull()?.takeIf { it.score > PART }

  /** How a [kind] with [host] takes the host [asked]: by its name, by a wildcard, or as a part of it; 0 when it does not. */
  private fun takes(kind: String, host: String, asked: String): Int {
    val under = host.removePrefix("*").takeIf { host.startsWith("*.") && asked.endsWith(it) }
    return when {
      host == asked -> EXACT
      // The wildcard of an Ingress stands for one name, that of a route for any number.
      under != null && (kind != INGRESS || '.' !in asked.removeSuffix(under)) -> COVERED
      asked in host -> PART
      else -> 0
    }
  }

  private fun runs(image: String, asked: String): Int =
    if (image == asked) EXACT else if (image.startsWith(asked) || "/$asked" in image) COVERED else if (asked in image) PART else 0

  /** [image] without the registry a runtime puts before a name that has none. */
  private fun plain(image: String): String = image.lowercase().removePrefix("docker.io/").removePrefix("library/")

  /** Every object that carries a [what], a host or the image of a workload, read now. A kind the credentials may not list is left out while another answers. */
  suspend fun read(what: Carried, kube: KubeClient, versionOf: VersionOf): List<Carrier> = coroutineScope {
    val types = if (what == Carried.HOST) listOfNotNull(ResourceTypes.forKind(INGRESS)) + ROUTES.mapNotNull { route(it, versionOf) } else RUNNING.mapNotNull(ResourceTypes::forKind)
    val answers =
      types
        .map { type ->
          async {
            try {
              Result.success(kube.access.list(Listed(type)) { namespace -> list(what, type, kube, namespace) })
            } catch (e: ListRefusedException) {
              Result.failure<List<Carrier>>(e)
            }
          }
        }
        .awaitAll()
    val refused = answers.firstOrNull()?.exceptionOrNull()
    if (refused != null && answers.all { it.isFailure }) throw refused
    answers.flatMap { it.getOrDefault(emptyList()) }
  }

  private suspend fun route(kind: String, versionOf: VersionOf): ResourceType? =
    versionOf(GatewayPages.GROUP, kind)?.let { ResourceType(kind, GatewayPages.GROUP, it, kind.lowercase() + "s", true) }

  private suspend fun list(what: Carried, type: ResourceType, kube: KubeClient, namespace: String?): List<Carrier> {
    val path = KubeClient.collection("/apis/${type.group}/${type.version}", type.plural, namespace)
    // Search lists the kinds of its index without their group.
    if (what == Carried.HOST) return hosts(type.kind, type.group.takeIf { ResourceTypes.forKind(type.kind) == null }, kube.raw(path))
    return printed(type, kube, namespace)
  }

  /** The objects of [type], whose Table view prints their images, with them. */
  internal suspend fun printed(type: ResourceType, kube: KubeClient, namespace: String?): List<Carrier> =
    images(type.kind, kube.raw(KubeClient.collection("/apis/${type.group}/${type.version}", type.plural, namespace) + "?includeObject=Metadata&resourceVersion=0", PodTable.ACCEPT))

  private const val INGRESS = "Ingress"

  /** The routes of the Gateway API that have hosts. */
  private val ROUTES = listOf("HTTPRoute", "GRPCRoute", "TLSRoute")

  /** The workloads whose Table view prints their images. */
  private val RUNNING = listOf("Deployment", "StatefulSet", "DaemonSet", "CronJob")

  /** A name of two parts or more, whose first may be a wildcard. */
  private val HOST = Regex("(\\*|[a-z0-9]([a-z0-9-]*[a-z0-9])?)(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+")

  private const val EXACT = 3
  private const val COVERED = 2
  private const val PART = 1
}
