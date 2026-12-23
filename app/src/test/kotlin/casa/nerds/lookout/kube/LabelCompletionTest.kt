package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LabelCompletionTest {

  private val name = "app.kubernetes.io/name"
  private val instance = "app.kubernetes.io/instance"

  private fun pod(i: Int, vararg labels: Pair<String, String>) = IndexedObject("Pod", "shop", "p-$i", labels.toMap())

  private val index =
    (1..6).map { pod(it, name to if (it < 5) "web" else "db", "app" to "shop", "pod-template-hash" to "h${it % 2}", "example.org/serial" to "s$it") } +
      pod(7, instance to "web", "app.kubernetes.io/managed-by" to "Helm") +
      pod(8, instance to "db")

  private fun keys(word: String, held: Set<String> = emptySet()) = LabelCompletion.keys(word, index, index, held)

  @Test
  fun keysComeMostCommonFirst() {
    assertEquals(listOf("$name=", "$instance=", "app.kubernetes.io/managed-by="), keys("app.kubernetes"))
    assertEquals(listOf("$name="), keys("App.kubernetes.io/n"))
    assertEquals(listOf("$instance=", "app.kubernetes.io/managed-by="), keys("app.kubernetes", held = setOf(name)))
  }

  @Test
  fun aKeyIsFoundByThePartAfterItsDomain() {
    assertEquals(listOf("$instance="), keys("inst"))
    assertEquals("too short to tell", emptyList<String>(), keys("in"))
  }

  @Test
  fun aWordThatMayBeANameGetsFewKeys() {
    assertEquals(listOf("app=", "$name=", "$instance="), keys("app"))
  }

  @Test
  fun keysNoOneSearchesByAreLeftOut() {
    assertEquals("a hash", emptyList<String>(), keys("pod-template"))
    assertEquals("a value of its own on each object", emptyList<String>(), keys("example.org"))
    val generated = listOf("controller-revision-hash", "pod-template-generation", "batch.kubernetes.io/controller-uid", "controller-uid", "statefulset.kubernetes.io/pod-name", "apps.kubernetes.io/pod-index", "kubernetes.io/metadata.name", "controller.kubernetes.io/hash", "beta.kubernetes.io/arch")
    for (k in generated) assertEquals(k, emptyList<String>(), listOf(pod(1, k to "a"), pod(2, k to "a")).let { LabelCompletion.keys(k.dropLast(1), it, it, emptySet()) })
    for (k in listOf("kubernetes.io/arch", "app.kubernetes.io/version", "topology.kubernetes.io/zone")) assertEquals(listOf("$k="), listOf(pod(1, k to "a"), pod(2, k to "a")).let { LabelCompletion.keys(k.dropLast(1), it, it, emptySet()) })
  }

  @Test
  fun valuesComeMostCommonFirst() {
    assertEquals(listOf("$name=web", "$name=db"), LabelCompletion.values("$name=", index))
    assertEquals(listOf("$name=db"), LabelCompletion.values("$name=D", index))
    assertEquals("a hash typed by hand still completes", listOf("pod-template-hash=h0", "pod-template-hash=h1"), LabelCompletion.values("pod-template-hash=", index))
  }

  @Test
  fun aFlagIsNoLabel() {
    assertTrue(LabelCompletion.hasKey("app="))
    assertFalse(LabelCompletion.hasKey("--tail=5"))
    assertFalse(LabelCompletion.hasKey("=web"))
    assertFalse(LabelCompletion.hasKey("app"))
  }
}
