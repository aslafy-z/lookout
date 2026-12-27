package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** When a restart leaves a workload on the build its machines already hold. */
class ImageKeptTest {
  private fun told(vararg containers: Pair<String, String?>, init: String = "[]"): String? {
    val list = containers.joinToString(",") { (image, policy) -> """{"name":"c","image":"$image"${policy?.let { ""","imagePullPolicy":"$it"""" }.orEmpty()}}""" }
    return ImageKept.of(Json.parseToJsonElement("""{"spec":{"template":{"spec":{"initContainers":$init,"containers":[$list]}}}}""").jsonObject)?.en()
  }

  @Test
  fun aMovingTagThatIsNotPulledAgainIsTold() {
    assertEquals("imagePullPolicy IfNotPresent: a machine that has web:latest keeps its build", told("registry.example:5000/shop/web:latest" to "IfNotPresent"))
    assertEquals("without a tag it is latest", "imagePullPolicy Never: a machine that has web keeps its build", told("web" to "Never"))
    assertEquals("imagePullPolicy IfNotPresent: a machine that has a:main, b:edge +1 keeps its build", told("a:main" to "IfNotPresent", "b:edge" to "IfNotPresent", "c:stable" to "IfNotPresent"))
    assertEquals("an init container runs again too", "imagePullPolicy IfNotPresent: a machine that has setup:main keeps its build", told("web:1.2" to "IfNotPresent", init = """[{"name":"i","image":"setup:main","imagePullPolicy":"IfNotPresent"}]"""))
  }

  @Test
  fun aTagOfOneBuildOrOnePulledEachTimeSaysNothing() {
    assertNull(told("web:latest" to "Always"))
    assertNull("a version", told("web:1.27-alpine" to "IfNotPresent"))
    assertNull("a commit", told("web:main-3f2a91c" to "IfNotPresent"))
    assertNull("a digest", told("web:latest@sha256:${"ab".repeat(32)}" to "IfNotPresent"))
    assertNull("not told by the object", told("web:latest" to null))
    assertNull(ImageKept.of(Json.parseToJsonElement("{}").jsonObject))
  }

  @Test
  fun onlyTheImagesOfTheFirstPolicyAreNamed() {
    assertEquals("imagePullPolicy Never: a machine that has a:main keeps its build", told("a:main" to "Never", "b:main" to "IfNotPresent"))
  }
}
