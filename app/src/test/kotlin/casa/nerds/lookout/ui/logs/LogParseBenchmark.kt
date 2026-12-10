package casa.nerds.lookout.ui.logs

import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Times how the lines of a log are split, on the JVM: a Talos kernel log of 2,035 lines (the size
 * the device measured), a pod's log with the API's timestamps, and the error words of each line
 * alone. `./gradlew testDebugUnitTest -Pscale --tests '*LogParseBenchmark'` runs it and writes
 * the table to `app/build/reports/log-parse-benchmark.md`.
 */
class LogParseBenchmark {
  private class Row(val name: String, val median: Double, val worst: Double)

  @Test
  fun lines() {
    assumeTrue("set -Pscale to run the log parse benchmark", System.getProperty("lookout.scale") == "true")
    val kernel = KernelCorpus.lines()
    val texts = kernel.map { LogLine.parseDmesg(it).text }
    // A pod's log: the same messages behind the timestamp the API adds.
    val pod = kernel.map { raw -> raw.substringAfter("[").replaceFirst("]: ", " ") }
    val cases =
      listOf(
        "Talos kernel: ${kernel.size} lines split" to { kernel.map { LogLine.parseDmesg(it) } },
        "Pod: ${pod.size} lines split" to { pod.map { LogLine.parse(it) } },
        "Error words of ${texts.size} lines" to { texts.count { ErrorWords.matches(it) } },
        "Error words of ${texts.size} lines, the regex alone" to { texts.count { ErrorWords.REGEX.containsMatchIn(it) } },
      )
    val rows =
      cases.map { (name, run) ->
        // Until the JIT has compiled it: at least 30 runs and half a second.
        val warmUntil = System.nanoTime() + 500_000_000
        var warm = 0
        while (warm < 30 || System.nanoTime() < warmUntil) {
          sink = run()
          warm++
        }
        val times = List(RUNS) { val t = System.nanoTime(); sink = run(); (System.nanoTime() - t) / 1e6 }.sorted()
        Row(name, times[RUNS / 2], times.last())
      }
    val table = buildString {
      appendLine("Log parse benchmark, JVM ${System.getProperty("java.version")}: median and worst of $RUNS runs after warm-up, in ms")
      appendLine()
      appendLine("| Case | Median ms | Worst ms |")
      appendLine("| --- | --- | --- |")
      rows.forEach { r -> appendLine("| ${r.name} | ${"%.2f".format(r.median)} | ${"%.2f".format(r.worst)} |") }
    }
    println(table)
    System.getProperty("lookout.scale.out")?.let { File(File(it).parentFile, "log-parse-benchmark.md").apply { parentFile?.mkdirs() }.writeText(table) }
  }

  private companion object {
    const val RUNS = 60

    /** Where each run's result goes, so the JIT cannot drop the work. */
    @Volatile var sink: Any? = null
  }
}
