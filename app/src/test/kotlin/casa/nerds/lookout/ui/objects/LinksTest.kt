package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.raw
import org.junit.Assert.assertEquals
import org.junit.Test

class LinksTest {
  private val service = Link(raw("svc"), "web", ObjectKey("Service", "shop", "web"))

  @Test
  fun theNamespaceComesFirst() {
    assertEquals(listOf(ObjectKey("Namespace", null, "shop"), service.target), withNamespace("shop", listOf(service)).map { it.target })
    assertEquals("an object with no other link has it too", 1, withNamespace("shop", emptyList()).size)
  }

  @Test
  fun anObjectOfTheWholeClusterHasNone() {
    assertEquals(listOf(service), withNamespace(null, listOf(service)))
  }

  @Test
  fun aLinkToTheSameNamespaceIsNotRepeated() {
    val same = Link(raw("namespace"), "shop", ObjectKey("Namespace", null, "shop"))
    val other = Link(raw("namespace"), "web", ObjectKey("Namespace", null, "web"))
    assertEquals(listOf("shop", "web"), withNamespace("shop", listOf(same, other)).map { it.name })
  }
}
