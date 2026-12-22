package casa.nerds.lookout.page

import casa.nerds.lookout.kube.ImageRef
import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Test

class CopiesTest {

  private fun List<PageCopy>.shown() = map { it.what.en() to it.text }

  @Test
  fun anImageOffersEachFormItHas() {
    val ref = ImageRef.parse("ghcr.io/org/app:v1@sha256:abc")
    assertEquals(
      listOf("image name" to "ghcr.io/org/app", "image with tag" to "ghcr.io/org/app:v1", "image with digest" to "ghcr.io/org/app@sha256:abc", "digest" to "sha256:abc"),
      Copies.image(ref).shown(),
    )
  }

  @Test
  fun anImageWithoutTagNorDigestOffersItsNameOnly() {
    assertEquals(listOf("image name" to "nginx"), Copies.image(ImageRef.parse("nginx")).shown())
    assertEquals(listOf("image name" to "nginx", "image with tag" to "nginx:1.27"), Copies.image(ImageRef.parse("nginx:1.27")).shown())
  }

  @Test
  fun aKeyAndItsValueCopyInFourForms() {
    assertEquals(
      listOf("value" to "web", "key" to "app.kubernetes.io/name", "key=value" to "app.kubernetes.io/name=web", "key: value" to "app.kubernetes.io/name: web"),
      Copies.keyValue("app.kubernetes.io/name", "web").shown(),
    )
  }

  @Test
  fun theYamlFormReadsBackAsTheSameString() {
    assertEquals("enabled: \"true\"", Copies.yaml("enabled", "true"))
    assertEquals("port: \"8080\"", Copies.yaml("port", "8080"))
    assertEquals("note: \"a: b\"", Copies.yaml("note", "a: b"))
    assertEquals("empty: \"\"", Copies.yaml("empty", ""))
    assertEquals("\"key with: colon\": v", Copies.yaml("key with: colon", "v"))
  }

  @Test
  fun aValueOfSeveralLinesIsALiteralBlock() {
    assertEquals("config: |\n  a: 1\n  b: 2", Copies.yaml("config", "a: 1\nb: 2\n"))
    assertEquals("config: |-\n  a: 1\n  b: 2", Copies.yaml("config", "a: 1\nb: 2"))
  }
}
