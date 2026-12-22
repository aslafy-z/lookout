package casa.nerds.lookout.demo

import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The schemas the demo cluster serves, as `dev/demo/schemas.py` wrote them from upstream: the
 * `openAPIV3Schema` of each version of its CRDs, put in the CRD as the API server serves it,
 * and the OpenAPI v3 document of each built-in group version, served at `/openapi/v3/...`.
 * [open] opens an asset of `demo/schemas/` by name, null when there is none. A CRD's schemas
 * are read the first time that CRD is read whole (a list of CRDs' metadata reads none) and kept;
 * a document is read each time it is asked for, as Lookout asks for it seldom and keeps it.
 */
class DemoSchemas(private val open: (String) -> InputStream?) {

  /** By CRD name, the schema of each version read so far, by version; [NONE] for a CRD with no file. */
  private val crds = ConcurrentHashMap<String, JsonObject>()

  private fun versions(name: String): JsonObject? =
    crds.getOrPut(name) { text("crds/$name.json")?.let { Json.parseToJsonElement(it) as? JsonObject } ?: NONE }.takeIf { it !== NONE }

  /**
   * [crd] with the schema of each of its versions, as the API server serves a CRD that has
   * them; [crd] itself when none is held. The note that calls it a schemaless stand-in goes.
   * [crd] is as the demo moves it in time: the schemas are put in after, so a time a schema
   * gives as a default stays as written.
   */
  fun withSchemas(crd: JsonObject): JsonObject {
    val name = ((crd["metadata"] as? JsonObject)?.get("name") as? JsonPrimitive)?.content ?: return crd
    if (name.contains('/') || name.contains("..")) return crd
    val versions = versions(name) ?: return crd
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
    return JsonObject(crd + ("spec" to JsonObject(spec + ("versions" to withVersions))) + ("metadata" to JsonObject(metadata + listOfNotNull(annotations?.let { "annotations" to it }))))
  }

  /** The OpenAPI v3 document served at [path] (`/openapi/v3/apis/apps/v1`), as text; null when the demo holds none there. */
  fun openApi(path: String): String? {
    val rest = path.removePrefix(OPENAPI).takeIf { it != path && it.isNotEmpty() } ?: return null
    val parts = rest.split('/')
    // `api/v1` and `apis/<group>/<version>`, as Kubernetes names its files: parts joined by two underscores.
    val valid = (parts.size == 2 && parts[0] == "api") || (parts.size == 3 && parts[0] == "apis")
    if (!valid || parts.any { it.isEmpty() || it.contains("..") }) return null
    return text("openapi/" + parts.joinToString("__") + ".json")
  }

  /**
   * The text of the file at [path], kept gzipped as `<path>.gz` in the sources. The APK build
   * stores a `.gz` asset unzipped under its name without `.gz`, so that name is read as it is.
   */
  private fun text(path: String): String? =
    open("$path.gz")?.let { input -> GZIPInputStream(input).use { it.readBytes().decodeToString() } } ?: open(path)?.use { it.readBytes().decodeToString() }

  companion object {
    /** Where the app keeps them, under its assets. */
    const val ASSETS = "demo/schemas/"
    private val NONE = JsonObject(emptyMap())
    private const val OPENAPI = "/openapi/v3/"

    /** What the capture's stand-in CRDs say of themselves, untrue once their schemas are put in. */
    private const val STAND_IN = "schemaless stand-in"
  }
}
