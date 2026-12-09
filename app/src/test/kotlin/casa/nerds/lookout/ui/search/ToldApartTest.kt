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
    assertEquals(emptyMap<String, String>(), toldApart(listOf("argocd-redis", "argocd-server", "argocd-dex", "argocd-repo-server")))
    assertEquals("both end in server", mapOf("argocd-notifications-server" to "…notifications-server", "argocd-applicationset-server" to "…applicationset-server"), toldApart(listOf("argocd-notifications-server", "argocd-applicationset-server")))
  }

  @Test
  fun aNameThatShowsWholeIsNeverCut() {
    assertEquals(emptyMap<String, String>(), toldApart(listOf("web-1", "web-1-a-b-web-1")))
    assertEquals("13 letters show whole", emptyMap<String, String>(), toldApart(listOf("argocd-server", "argocd-xserver")))
  }
}
