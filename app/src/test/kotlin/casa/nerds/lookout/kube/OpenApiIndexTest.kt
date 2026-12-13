package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenApiIndexTest {

  private val apps = javaClass.getResource("/openapi/apps-v1.json")!!.readText()

  @Test
  fun everySchemaOfTheDocumentIsIndexedByName() {
    val index = OpenApiIndex.of(apps)!!
    assertEquals(15, index.names.size)
    assertTrue("io.k8s.api.apps.v1.Deployment" in index.names)
    assertEquals("Deployment enables declarative updates for Pods and ReplicaSets.", index.schema("io.k8s.api.apps.v1.Deployment")!!["description"]!!.toString().trim('"'))
    assertNull(index.schema("io.k8s.api.apps.v1.Nothing"))
  }

  @Test
  fun valuesAroundTheSchemasAreSteppedOverWhateverTheyHold() {
    val text =
      """
      {"openapi":"3.0.0","paths":{"/a":{"get":{"x":["}","{",{"y":"\"]"}]}}},
       "components":{"securitySchemes":{"b":{}},"schemas":{"a.v1.Empty":{},"a.v1.Quoted\"Name":{"type":"string","enum":["a,b","}"]},"a.v1.N":{"minimum":-1.5e3,"nullable":true}}}}
      """.trimIndent()
    val index = OpenApiIndex.of(text)!!
    assertEquals(listOf("a.v1.Empty", "a.v1.Quoted\"Name", "a.v1.N"), index.names.toList())
    assertEquals("""{"type":"string","enum":["a,b","}"]}""", index.schema("a.v1.Quoted\"Name").toString())
    assertEquals("""{"minimum":-1.5e3,"nullable":true}""", index.schema("a.v1.N").toString())
    assertTrue(index.mentions("a.v1.N", "nullable"))
    assertFalse(index.mentions("a.v1.Empty", "nullable"))
  }

  @Test
  fun aTextThatIsNoOpenApiDocumentGivesNoIndex() {
    assertNull(OpenApiIndex.of("""{"kind":"Status","code":404}"""))
    assertNull(OpenApiIndex.of("""{"components":{"schemas":{"a":{"b":"""))
    assertNull(OpenApiIndex.of("not json"))
    assertNotNull(OpenApiIndex.of("""{"components":{"schemas":{}}}"""))
  }
}
