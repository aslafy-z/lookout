package casa.nerds.lookout.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class AboutTest {

  @Test
  fun theBlockListsOneVersionPerLine() {
    assertEquals("Lookout: edge-41-abc1234 (41)\nKubernetes: v1.36.4", About.block(listOf("Lookout" to "edge-41-abc1234 (41)", "Kubernetes" to "v1.36.4")))
  }

  @Test
  fun theIssueOpensWithTheBlockInItsBody() {
    assertEquals("https://github.com/aslafy-z/lookout/issues/new?body=Lookout%3A%20dev%20%281%29%0ATalos%3A%20v1.14.7%0A%0A", About.issueUrl("Lookout: dev (1)\nTalos: v1.14.7"))
  }

  @Test
  fun aBlockTooLongForAnAddressIsLeftOut() {
    assertEquals("https://github.com/aslafy-z/lookout/issues/new", About.issueUrl("x".repeat(3000)))
  }

  @Test
  fun readsLibrariesWithTheirLicenseNames() {
    val json =
      """
      {"libraries":[
        {"uniqueId":"com.squareup.okhttp3:okhttp","artifactVersion":"5.5.1","name":"okhttp","website":"https://square.github.io/okhttp/","licenses":["Apache-2.0"]},
        {"uniqueId":"org.example:bare","licenses":[]}
      ],"licenses":{"Apache-2.0":{"name":"Apache License 2.0"}}}
      """
    assertEquals(
      listOf(Library("bare", "org.example:bare", emptyList(), null), Library("okhttp", "com.squareup.okhttp3:okhttp:5.5.1", listOf("Apache License 2.0"), "https://square.github.io/okhttp/")),
      About.libraries(json),
    )
  }
}
