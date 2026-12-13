package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImageRefTest {

  @Test
  fun aLibraryImageKeepsItsShortName() {
    assertEquals(ImageRef("nginx", null, null), ImageRef.parse("nginx"))
    assertEquals(ImageRef("nginx", "1.27", null), ImageRef.parse("nginx:1.27"))
    assertEquals(ImageRef("docker.io/library/nginx", "1.27", null), ImageRef.parse("docker.io/library/nginx:1.27"))
  }

  @Test
  fun aRegistryPortIsNotATag() {
    assertEquals(ImageRef("localhost:5000/app", null, null), ImageRef.parse("localhost:5000/app"))
    assertEquals(ImageRef("registry.example.com:5000/team/app", "v2", null), ImageRef.parse("registry.example.com:5000/team/app:v2"))
    // An IPv6 registry: its address and port hold colons, none of them a tag.
    assertEquals(ImageRef("[::1]:5000/a", null, null), ImageRef.parse("[::1]:5000/a"))
    assertEquals(ImageRef("[::1]:5000/a", "t", null), ImageRef.parse("[::1]:5000/a:t"))
  }

  @Test
  fun aTagAndADigestBothSplit() {
    val ref = ImageRef.parse("ghcr.io/org/app:v1.2.3@sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef")
    assertEquals("ghcr.io/org/app", ref.name)
    assertEquals("v1.2.3", ref.tag)
    assertEquals("sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef", ref.digest)
    assertEquals("ghcr.io/org/app:v1.2.3", ref.tagged)
    assertEquals("ghcr.io/org/app@sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef", ref.pinned)
  }

  @Test
  fun aDigestWithoutATag() {
    val ref = ImageRef.parse("localhost:5000/app@sha256:abc")
    assertEquals(ImageRef("localhost:5000/app", null, "sha256:abc"), ref)
    assertNull(ref.tagged)
    assertEquals("localhost:5000/app@sha256:abc", ref.pinned)
  }

  @Test
  fun aDigestTheRuntimeTellsFillsOnlyAMissingOne() {
    assertEquals("sha256:run", ImageRef.parse("nginx:1.27").at("sha256:run").digest)
    assertEquals("sha256:own", ImageRef.parse("nginx@sha256:own").at("sha256:run").digest)
    assertNull(ImageRef.parse("nginx").at(null).digest)
  }
}
