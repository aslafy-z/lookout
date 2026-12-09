package casa.nerds.lookout.ui.search

import org.junit.Assert.assertEquals
import org.junit.Test

class ToldApartTest {

  @Test
  fun namesThatWouldReadAlikeShowWhereTheyPart() {
    assertEquals(
      mapOf("argocd-application-controller" to "…-controller", "argocd-applicationset-controller" to "…set-controller"),
      toldApart(listOf("argocd-application-controller", "argocd-applicationset-controller", "argocd-server")),
    )
  }

  @Test
  fun namesThatReadApartStayWhole() {
    assertEquals(emptyMap<String, String>(), toldApart(listOf("argocd-redis", "argocd-server", "argocd-dex")))
    assertEquals("both end in server", mapOf("argocd-server" to "…server", "argocd-repo-server" to "…repo-server"), toldApart(listOf("argocd-server", "argocd-repo-server")))
  }

  @Test
  fun aNameTheOtherStartsWithStaysWhole() {
    assertEquals(mapOf("web-1-a-b-web-1" to "…-a-b-web-1"), toldApart(listOf("web-1", "web-1-a-b-web-1")))
  }
}
