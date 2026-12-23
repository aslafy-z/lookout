package casa.nerds.lookout.demo

import casa.nerds.lookout.kube.KindSchemas
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.OpenApiIndex
import casa.nerds.lookout.kube.SchemaFields
import casa.nerds.lookout.kube.SchemaSkeleton
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The demo serves the schemas of its CRDs and the OpenAPI documents of its built-in groups, as the assets the app ships hold them. */
class DemoSchemasTest {

  private fun asset(name: String) = listOf("src/main/assets/demo/$name", "app/src/main/assets/demo/$name").map(::File).first { it.exists() }

  private val schemas = DemoSchemas { name -> asset("schemas").resolve(name).takeIf { it.exists() }?.inputStream() }
  private val data = asset("cluster.json").inputStream().use(DemoData::read)
  private val kube = KubeClient(DemoHttp.SERVER, DemoHttp.client(OkHttpClient()) { DemoApi(data, schemas = schemas) })

  private fun crds(): List<JsonObject> = runBlocking { kube.raw("/apis/apiextensions.k8s.io/v1/customresourcedefinitions")["items"]!!.jsonArray.map { it.jsonObject } }

  @Test
  fun everyCrdOfTheDemoCarriesTheSchemaOfEachVersion() {
    val crds = crds()
    assertTrue(crds.size >= 30)
    for (crd in crds) {
      val name = (crd["metadata"]!!.jsonObject["name"] as JsonPrimitive).content
      val versions = KindSchemas.fromCrd(crd)
      assertTrue(name, versions.isNotEmpty())
      versions.forEach { assertNotNull("$name ${it.name}", it.schema) }
      val annotations = crd["metadata"]!!.jsonObject["annotations"]?.jsonObject.orEmpty()
      assertFalse(name, annotations.values.any { (it as? JsonPrimitive)?.content?.contains("schemaless") == true })
    }
  }

  @Test
  fun aCrdReadByNameIsExplainedAndGivesASkeleton() = runBlocking {
    val crd = kube.raw("/apis/apiextensions.k8s.io/v1/customresourcedefinitions/httproutes.gateway.networking.k8s.io")
    val schema = KindSchemas.fromCrd(crd).single { it.name == "v1" }.schema!!
    assertTrue(schema.root["properties"]!!.jsonObject.containsKey("spec"))
    assertNotNull(SchemaSkeleton.fromCrd(crd, "v1"))
    val application = kube.raw("/apis/apiextensions.k8s.io/v1/customresourcedefinitions/applications.argoproj.io")
    assertTrue(SchemaFields.fromCrd(application, "v1alpha1").any { it.name == "project" })
  }

  @Test
  fun theKindsOfCrossplaneAreExplainedAsAnyOther() = runBlocking {
    suspend fun fields(crd: String, version: String): Set<String> {
      val schema = KindSchemas.fromCrd(kube.raw("/apis/apiextensions.k8s.io/v1/customresourcedefinitions/$crd")).single { it.name == version }.schema!!
      return schema.root["properties"]!!.jsonObject["spec"]!!.jsonObject["properties"]!!.jsonObject.keys
    }
    // The composites get theirs from their definition, with what Crossplane adds to it.
    assertEquals(setOf("host", "signIn", "crossplane"), fields("publishedapps.platform.example.com", "v1alpha1"))
    assertTrue("package" in fields("providers.pkg.crossplane.io", "v1"))
    assertTrue("forProvider" in fields("objects.kubernetes.m.crossplane.io", "v1alpha1"))
    assertTrue("forProvider" in fields("clients.openidclient.keycloak.m.crossplane.io", "v1alpha1"))
  }

  @Test
  fun aTimeASchemaGivesAsADefaultIsNotMovedWithTheDemo() = runBlocking {
    val crd = kube.raw("/apis/apiextensions.k8s.io/v1/customresourcedefinitions/gatewayclasses.gateway.networking.k8s.io")
    val status = KindSchemas.fromCrd(crd).single().schema!!.root["properties"]!!.jsonObject["status"]!!.jsonObject
    val condition = status["default"]!!.jsonObject["conditions"]!!.jsonArray.first().jsonObject
    assertEquals("1970-01-01T00:00:00Z", (condition["lastTransitionTime"] as JsonPrimitive).content)
  }

  @Test
  fun aDryRunOfAChangeToACrdKeepsItsSchemas() {
    val url = "${DemoHttp.SERVER}/apis/apiextensions.k8s.io/v1/customresourcedefinitions/httproutes.gateway.networking.k8s.io?dryRun=All".toHttpUrl()
    val answer = DemoApi(data, schemas = schemas).answer("PATCH", url, null, """{"metadata":{"labels":{"team":"web"}}}""", upgrade = false, contentType = DemoPatch.MERGE)
    assertEquals(200, answer.code)
    val changed = Json.parseToJsonElement(answer.body).jsonObject
    assertNotNull(KindSchemas.fromCrd(changed).single().schema)
    assertEquals("web", (changed["metadata"]!!.jsonObject["labels"]!!.jsonObject["team"] as JsonPrimitive).content)
  }

  @Test
  fun servesTheOpenApiDocumentOfABuiltInGroup() = runBlocking {
    val index = OpenApiIndex.of(kube.text("/openapi/v3/apis/apps/v1"))!!
    val deployment = KindSchemas.fromOpenApi(index, "apps", "v1", "Deployment")
    assertNotNull(deployment)
    assertTrue(SchemaFields.fromOpenApi(kube.raw("/openapi/v3/apis/apps/v1"), "apps", "v1", "Deployment").any { it.name == "replicas" })
    assertNotNull(KindSchemas.fromOpenApi(OpenApiIndex.of(kube.text("/openapi/v3/api/v1"))!!, "", "v1", "Pod"))
  }

  @Test
  fun aGroupOfCrdsHasNoDocumentSoItsKindsAreReadFromTheirCrd() = runBlocking {
    val missing = runCatching { kube.text("/openapi/v3/apis/argoproj.io/v1alpha1") }.exceptionOrNull()
    assertEquals(404, (missing as KubeApiException).code)
  }

  @Test
  fun readsTheFilesTheApkStoresUnzipped() {
    // The APK build unzips a `.gz` asset and drops the `.gz` from its name.
    val unzipped =
      DemoSchemas { name ->
        if (name.endsWith(".gz")) null else asset("schemas").resolve("$name.gz").takeIf { it.exists() }?.let { java.util.zip.GZIPInputStream(it.inputStream()) }
      }
    assertNotNull(unzipped.openApi("/openapi/v3/apis/batch/v1"))
    val crd = Json.parseToJsonElement("""{"metadata":{"name":"certificates.cert-manager.io"},"spec":{"versions":[{"name":"v1"}]}}""").jsonObject
    assertTrue(unzipped.withSchemas(crd).toString().contains("openAPIV3Schema"))
  }

  @Test
  fun takesOnlyThePathsOfADocument() {
    assertNull(schemas.openApi("/openapi/v3/apis/../crds"))
    assertNull(schemas.openApi("/openapi/v3/apis/apps"))
    assertNull(schemas.openApi("/openapi/v3/"))
    assertNull(schemas.openApi("/version"))
    assertNotNull(schemas.openApi("/openapi/v3/apis/batch/v1"))
  }

  @Test
  fun aDemoWithoutSchemasServesItsCrdsAsCaptured() = runBlocking {
    val bare = KubeClient(DemoHttp.SERVER, DemoHttp.client(OkHttpClient()) { DemoApi(data) })
    val crd = bare.raw("/apis/apiextensions.k8s.io/v1/customresourcedefinitions/httproutes.gateway.networking.k8s.io")
    assertNull(KindSchemas.fromCrd(crd).single().schema)
    assertEquals(404, (runCatching { bare.text("/openapi/v3/apis/apps/v1") }.exceptionOrNull() as KubeApiException).code)
  }
}
