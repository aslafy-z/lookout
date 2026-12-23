package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TyposTest {

  private fun found(word: String, name: String) = Typos(word).find(name)?.let { name.substring(it.range) }

  @Test
  fun oneMistakeOfEachKindIsFound() {
    assertEquals("missing", "grafana", found("grafna", "grafana-59666f7c59-7kwbz"))
    assertEquals("too many", "grafana", found("graffana", "grafana"))
    assertEquals("wrong", "grafana", found("grafqna", "grafana"))
    assertEquals("swapped", "grafana", found("garfana", "grafana"))
    assertEquals("first letter", "grafana", found("hrafana", "grafana"))
    assertEquals("in a later word", "server", found("sevrer", "immich-server"))
  }

  @Test
  fun twoMistakesNeedEightLetters() {
    assertEquals("prometheus", found("promehteuss", "prometheus-k8s-0"))
    assertNull(found("grfna", "grafana"))
    assertNull("too short to tell", found("lok", "loki"))
  }

  @Test
  fun aWordStillBeingTypedIsFound() {
    assertEquals("promet", found("prmoet", "prometheus-k8s-0"))
  }

  @Test
  fun aMatchStartsWithAWordOfTheName() {
    assertNull(found("fanna", "grafana"))
  }

  @Test
  fun aDigitIsNoMistake() {
    assertNull(found("worker-9", "worker-1"))
    assertNull(found("10.0.0.5", "10.0.0.6"))
    assertEquals("worker-1", found("wroker-1", "worker-1"))
  }

  @Test
  fun oneInstanceReadsManyNames() {
    val typos = Typos("grafna")
    assertEquals(1, typos.find("grafana")?.edits)
    assertNull(typos.find("loki"))
    assertNull(typos.find(""))
    assertEquals(1, typos.find("grafana")?.edits)
  }
}
