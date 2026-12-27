package casa.nerds.lookout.ui.settings

import casa.nerds.lookout.kube.AccessView
import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadsOnlyTest {
  private fun access(vararg namespaces: String, whole: Boolean = false, closed: Set<String> = emptySet()) = AccessView(everyNamespace = whole, namespaces = namespaces.toList(), nodes = whole, closed = closed)

  @Test
  fun aClusterTriedSaysWhatOfItIsRead() {
    assertNull(readsOnly(access("shop", whole = true)))
    assertEquals("reads shop only", readsOnly(access("shop"))?.en())
    assertEquals("reads shop, shop-dev only", readsOnly(access("shop", "shop-dev"))?.en())
    assertEquals("may not list across the cluster", readsOnly(access())?.en())
    // The kubeconfig names a namespace where the account has nothing.
    assertEquals("may not list pods in default", readsOnly(access("default", closed = setOf("default")))?.en())
    assertEquals("reads shop only", readsOnly(access("default", "shop", closed = setOf("default")))?.en())
  }

  @Test
  fun aNamespaceIsAskedForOnlyWhenNoneIsRead() {
    assertTrue(asksNamespace(access()))
    assertFalse(asksNamespace(access("shop")))
    assertTrue(asksNamespace(access("default", closed = setOf("default"))))
    assertFalse(asksNamespace(access("default", "shop", closed = setOf("default"))))
    assertFalse("a cluster read whole needs none", asksNamespace(access(whole = true)))
  }
}
