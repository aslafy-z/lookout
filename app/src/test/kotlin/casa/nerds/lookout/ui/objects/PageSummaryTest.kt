package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.page.PageModel
import casa.nerds.lookout.page.PagePart
import casa.nerds.lookout.page.PageProblem
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PageSummaryTest {
  private val zone = ZoneId.of("Europe/Paris")
  private val web = ObjectKey("Deployment", "shop", "web")
  private val page = PageModel(title = "web", subtitle = "", copies = emptyList(), yaml = "")

  private fun told(key: ObjectKey, model: PageModel, cluster: String? = "lab") = PageSummary.of(key, model, cluster, zone)?.en()?.lines()

  @Test
  fun anObjectInTroubleSaysWhatIsWrongAndSinceWhen() {
    val card = PageProblem.card(raw("0 of 3 ready"), raw("exceeded quota: small"), PageHealth.FAIL, Instant.parse("2026-12-24T20:14:00Z"))
    assertEquals(
      listOf(
        "Deployment shop/web · lab",
        "0 of 3 ready · since 2026-12-24 21:14 +01:00",
        "exceeded quota: small",
        "kubectl -n shop describe deployment web",
        "lookout://object/Deployment/shop/web?cluster=lab",
      ),
      told(web, page.copy(failure = card)),
    )
  }

  @Test
  fun anObjectThatIsFineSaysItsState() {
    assertEquals("3 of 3 ready", told(web, page.copy(headline = raw("3 of 3 ready")))?.get(1))
    assertEquals("Deployment shop/web", told(web, page.copy(headline = raw("3 of 3 ready")), cluster = null)?.first())
  }

  @Test
  fun aNamespaceSaysWhatNeedsALookInIt() {
    val lines = told(ObjectKey("Namespace", null, "shop"), page.copy(headline = raw("Active"), part = PagePart(PageHealth.FAIL, raw("2 failing pods"))))
    assertEquals(listOf("Namespace shop · lab", "Active", "2 failing pods", "kubectl describe namespace shop"), lines?.take(4))
  }

  @Test
  fun aPageWithNoStateHasNoSummary() {
    assertNull(told(ObjectKey("ConfigMap", "shop", "settings"), page))
  }

  @Test
  fun theCommandNamesTheGroupOfACustomKindAndQuotesWhatAShellWouldRead() {
    assertEquals("kubectl -n media describe certificate.cert-manager.io tls", PageSummary.command(ObjectKey("Certificate", "media", "tls", "cert-manager.io")))
    assertEquals("kubectl -n media describe ingress tv", PageSummary.command(ObjectKey("Ingress", "media", "tv", "networking.k8s.io")))
    assertEquals("kubectl describe clusterrole system:node", PageSummary.command(ObjectKey("ClusterRole", null, "system:node")))
    assertEquals("kubectl describe clusterrole 'a; b'\\''s'", PageSummary.command(ObjectKey("ClusterRole", null, "a; b's")))
  }
}
