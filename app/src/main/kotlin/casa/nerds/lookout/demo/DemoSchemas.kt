package casa.nerds.lookout.demo

import java.io.InputStream
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The schemas the demo cluster serves, as `dev/demo/schemas.py` wrote them from upstream: the
 * `openAPIV3Schema` of each version of its CRDs, put in the CRD as the API server serves it,
 * and the OpenAPI v3 document of each built-in group version, served at `/openapi/v3/...`.
 * [open] opens an asset of `demo/schemas/` by name, null when there is none. Each is read on
 * the first ask: a demo that never explains a kind never reads them.
 */
class DemoSchemas(private val open: (String) -> InputStream?) {

  /** By CRD name, the schema of each version, by version. */
  private val crds: Map<String, JsonObject> by lazy {
    open(CRDS)?.let { unzipped(it) }?.let { (Json.parseToJsonElement(it) as? JsonObject)?.mapValues { (_, v) -> v as? JsonObject ?: JsonObject(emptyMap()) } }.orEmpty()
  }

  /** The CRDs given schemas, by name, with the one they were made from: a list read twice gives the same objects without a second pass. */
  private val given = java.util.concurrent.ConcurrentHashMap<String, Pair<JsonObject, JsonObject>>()

  /**
   * [crd] with the schema of each of its versions, as the API server serves a CRD that has
   * them; [crd] itself when none is held. The note that calls it a schemaless stand-in goes.
   */
  fun withSchemas(crd: JsonObject): JsonObject {
    val name = ((crd["metadata"] as? JsonObject)?.get("name") as? JsonPrimitive)?.content ?: return crd
    given[name]?.takeIf { it.first == crd }?.let { return it.second }
    val versions = crds[name] ?: return crd
    val spec = crd["spec"] as? JsonObject ?: return crd
    val listed = spec["versions"] as? JsonArray ?: return crd
    val withVersions =
      JsonArray(
        listed.map { v ->
          val version = v as? JsonObject ?: return@map v
          val schema = (version["name"] as? JsonPrimitive)?.content?.let { versions[it] } ?: return@map version
          JsonObject(version + ("schema" to JsonObject(mapOf("openAPIV3Schema" to schema))))
        }
      )
    val metadata = crd["metadata"] as JsonObject
    val annotations = (metadata["annotations"] as? JsonObject)?.let { a -> JsonObject(a.filterValues { (it as? JsonPrimitive)?.content?.contains(STAND_IN) != true }) }
    val served = JsonObject(crd + ("spec" to JsonObject(spec + ("versions" to withVersions))) + ("metadata" to JsonObject(metadata + listOfNotNull(annotations?.let { "annotations" to it }))))
    given[name] = crd to served
    return served
  }

  /** The OpenAPI v3 document served at [path] (`/openapi/v3/apis/apps/v1`), as text; null when the demo holds none there. */
  fun openApi(path: String): String? {
    val rest = path.removePrefix(OPENAPI).takeIf { it != path && it.isNotEmpty() } ?: return null
    val parts = rest.split('/')
    // `api/v1` and `apis/<group>/<version>`, as Kubernetes names its files: parts joined by two underscores.
    val valid = (parts.size == 2 && parts[0] == "api") || (parts.size == 3 && parts[0] == "apis")
    if (!valid || parts.any { it.isEmpty() || it.contains("..") }) return null
    return open("openapi/" + parts.joinToString("__") + ".json.gz")?.let { unzipped(it) }
  }

  private fun unzipped(input: InputStream): String = GZIPInputStream(input).use { it.readBytes().decodeToString() }

  companion object {
    /** Where the app keeps them, under its assets. */
    const val ASSETS = "demo/schemas/"
    private const val CRDS = "crds.json.gz"
    private const val OPENAPI = "/openapi/v3/"

    /** What the capture's stand-in CRDs say of themselves, untrue once their schemas are put in. */
    private const val STAND_IN = "schemaless stand-in"
  }
}
