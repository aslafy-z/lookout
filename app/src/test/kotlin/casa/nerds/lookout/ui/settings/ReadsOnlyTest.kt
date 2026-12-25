package casa.nerds.lookout.ui.settings

import casa.nerds.lookout.kube.AccessView
import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadsOnlyTest {
  private fun access(vararg namespaces: String, whole: Boolean = false) = AccessView(everyNamespace = whole, namespaces = namespaces.toList(), nodes = whole)

  @Test
  fun aClusterTriedSaysWhatOfItIsRead() {
    assertNull(readsOnly(access("shop", whole = true)))
    assertEquals("reads shop only", readsOnly(access("shop"))?.en())
    assertEquals("reads shop, shop-dev only", readsOnly(access("shop", "shop-dev"))?.en())
    assertEquals("may not list across the cluster", readsOnly(access())?.en())
  }

  @Test
  fun aNamespaceIsAskedForOnlyWhenNoneIsRead() {
    assertTrue(asksNamespace(access()))
    assertFalse(asksNamespace(access("shop")))
    assertFalse("a cluster read whole needs none", asksNamespace(access(whole = true)))
  }
}
