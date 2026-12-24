package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import org.junit.Assert.assertEquals
import org.junit.Test

class LinksTest {
  private val service = Link(raw("svc"), "web", ObjectKey("Service", "shop", "web"))

  @Test
  fun theNamespaceComesLast() {
    assertEquals(listOf(service.target, ObjectKey("Namespace", null, "shop")), withNamespace("shop", listOf(service)).map { it.target })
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
    assertEquals(listOf("web", "shop"), withNamespace("shop", listOf(same, other)).map { it.name })
  }

  @Test
  fun whatAPodWaitsForComesFirst() {
    val config = Link(raw("cm"), "settings", ObjectKey("ConfigMap", "shop", "settings"))
    val secret = Link(raw("secret"), "db-app", ObjectKey("Secret", "shop", "db-app"))
    val links = missingFirst(Ref("Secret", "shop", "db-app"), listOf(service, config, secret))
    assertEquals(listOf("missing secret" to "db-app", "svc" to "web", "cm" to "settings"), links.map { it.label.en() to it.name })
    assertEquals("the page of the object says what is to make it", secret.target, links.first().target)
  }

  @Test
  fun whatChangedSinceItWasReadComesFirst() {
    val config = Link(raw("cm"), "settings", ObjectKey("ConfigMap", "shop", "settings"))
    val secret = Link(raw("secret"), "db-app", ObjectKey("Secret", "shop", "db-app"))
    val links = changedFirst(setOf(Ref("Secret", "shop", "db-app")), listOf(config, secret))
    assertEquals(listOf("changed since start, secret" to "db-app", "cm" to "settings"), links.map { it.label.en() to it.name })
    assertEquals(listOf(config, secret), changedFirst(emptySet(), listOf(config, secret)))
  }

  @Test
  fun linksStayInOrderWhenNothingIsMissing() {
    assertEquals(listOf(service), missingFirst(null, listOf(service)))
    assertEquals("one the page does not link", listOf(service), missingFirst(Ref("Secret", "shop", "other"), listOf(service)))
  }
}
