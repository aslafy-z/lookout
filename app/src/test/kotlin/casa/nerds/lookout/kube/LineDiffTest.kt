package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LineDiffTest {

  private fun lines(vararg l: String) = l.joinToString("\n", postfix = "\n")

  private val same = DiffMark.SAME
  private val added = DiffMark.ADDED
  private val removed = DiffMark.REMOVED
  private val where = DiffMark.WHERE

  @Test
  fun identicalDocumentsHaveNoDiff() {
    assertTrue(LineDiff.of(lines("a: 1", "b: 2"), lines("a: 1", "b: 2")).isEmpty())
  }

  @Test
  fun aChangedLineComesWithItsContextAndNothingElse() {
    val before = (1..20).map { "k$it: $it" }
    val after = before.toMutableList().also { it[9] = "k10: ten" }
    val diff = LineDiff.of(before.joinToString("\n"), after.joinToString("\n"), context = 2)
    assertEquals(
      listOf(
        DiffLine(where, "top"),
        DiffLine(same, "k8: 8"),
        DiffLine(same, "k9: 9"),
        DiffLine(removed, "k10: 10"),
        DiffLine(added, "k10: ten"),
        DiffLine(same, "k11: 11"),
        DiffLine(same, "k12: 12"),
      ),
      diff,
    )
  }

  @Test
  fun changesFarApartAreSeparateRunsAndCloseOnesAreOne() {
    val before = (1..40).map { "k$it: $it" }
    val far = before.toMutableList().also { it[2] = "k3: x"; it[30] = "k31: x" }
    assertEquals(2, LineDiff.of(before.joinToString("\n"), far.joinToString("\n"), context = 3).count { it.mark == where })
    val close = before.toMutableList().also { it[2] = "k3: x"; it[8] = "k9: x" }
    val one = LineDiff.of(before.joinToString("\n"), close.joinToString("\n"), context = 3)
    assertEquals(1, one.count { it.mark == where })
    assertEquals(2, one.count { it.mark == added })
  }

  @Test
  fun addedAndRemovedLinesAtTheEdges() {
    assertEquals(listOf(DiffLine(where, "top"), DiffLine(added, "z: 0"), DiffLine(same, "a: 1")), LineDiff.of(lines("a: 1"), lines("z: 0", "a: 1")))
    assertEquals(listOf(DiffLine(where, "top"), DiffLine(same, "a: 1"), DiffLine(removed, "b: 2")), LineDiff.of(lines("a: 1", "b: 2"), lines("a: 1")))
  }

  @Test
  fun aRunIsHeadedByTheKeysAboveIt() {
    val before =
      lines(
        "spec:",
        "  replicas: 2",
        "  template:",
        "    spec:",
        "      containers:",
        "      - name: web",
        "        image: nginx:1.27",
        "        resources:",
        "          limits:",
        "            memory: 128Mi",
        "      - name: sidecar",
        "        image: envoy:1.31",
        "        resources:",
        "          limits:",
        "            memory: 64Mi",
      )
    val diff = LineDiff.of(before, before.replace("memory: 64Mi", "memory: 96Mi"), context = 1)
    assertEquals("spec › template › spec › containers › name: sidecar › resources › limits", diff.first().text)
    assertEquals(listOf(DiffLine(same, "          limits:"), DiffLine(removed, "            memory: 64Mi"), DiffLine(added, "            memory: 96Mi")), diff.drop(1))
  }

  @Test
  fun anAddedListItemIsHeadedByItsList() {
    val before = lines("spec:", "  containers:", "  - name: web", "    env:", "    - name: MODE", "      value: prod", "    image: nginx")
    val after = lines("spec:", "  containers:", "  - name: web", "    env:", "    - name: MODE", "      value: prod", "    - name: LOG", "      value: debug", "    image: nginx")
    val diff = LineDiff.of(before, after, context = 0)
    assertEquals(listOf(DiffLine(where, "spec › containers › name: web › env"), DiffLine(added, "    - name: LOG"), DiffLine(added, "      value: debug")), diff)
  }

  @Test
  fun theCopyMarksEachLine() {
    val text = LineDiff.text(LineDiff.of(lines("a:", "  b: 1", "  c: 3"), lines("a:", "  b: 2", "  c: 3")))
    assertEquals("@@ a\n  a:\n-   b: 1\n+   b: 2\n    c: 3\n", text)
  }
}
