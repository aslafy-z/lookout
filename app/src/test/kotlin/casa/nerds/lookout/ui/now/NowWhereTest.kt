package casa.nerds.lookout.ui.now

import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.TalosItem
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NowWhereTest {
  @Test
  fun theKindComesFirstThenTheNamespace() {
    fun module(namespace: String) = AttentionItem.OfModule(IntegrationKind.CROSSPLANE, "Website", "platform.example.com", namespace, "blog", raw("not ready"), failing = true, "failing")
    assertEquals("Website · web", whereOf(module("web"))?.en())
    assertEquals("one of the whole cluster has no namespace", "Website", whereOf(module(""))?.en())
  }

  @Test
  fun anItemWhoseTitleSaysWhatItIsHasNone() {
    assertNull(whereOf(TalosItem.Services("cp-1", "192.0.2.1", listOf("etcd"))))
    assertNull(whereOf(AttentionItem.Alert("Down", emptyList())))
  }
}
