package casa.nerds.lookout.ui.logs

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The error words of a line: a cheap pass first, the regex only on the lines it lets through, with the same answer. */
class ErrorWordsTest {
  /** Pieces that make or nearly make an error line, in every case, at the start and further in. */
  private val pieces =
    listOf(
      "error", "Error", "ERROR", "errors", "interrupt", "terror", "ERR", "ERRO", "Err", "err", "FTL", "ftl", "FATA", "fatal", "Fatal", "PNC", "PANI", "panic",
      "DPANIC", "CRIT", "CRITICAL", "crit", "critical", "EMERG", "EMERGENCY", "emerg", "SEVERE", "severe", "exception", "NullPointerException", "Traceback",
      "traceback", "[crit]", "[alert]", "[emerg]", "[ssl:emerg]", "[ERR]", "[ERRO]", "[warn]", "alert", "E1210 08:14:02.118123       1 ", "F1210 08:14:02.1 7 ",
      "I1210 08:14:02.118123       1 ", "E12", "level=error", "zap.ERROR", "app.CRITICAL", "_error_", "error_count", "errorless", "ünïcödé", "ERRØR", " ", "\t", ":",
      "[", "]", ".", "x", "0", "RuntimeException:", "[ONNXRuntimeError]", "ValueError", "lastError", "lastError: ", "LastError:<nil>", "OnError=", "IOException", "kern: info:", "eth0: renamed from tmp0cf29", "E\u0661\u0662\u0661\u0660 ",
    )

  @Test
  fun thePassBeforeTheRegexNeverChangesTheAnswer() {
    val random = Random(1210)
    val made = List(20_000) { List(random.nextInt(1, 7)) { pieces[random.nextInt(pieces.size)] }.joinToString(if (random.nextBoolean()) " " else "") }
    val lines = made + pieces + KernelCorpus.lines()
    for (text in lines) assertEquals(text, ErrorWords.REGEX.containsMatchIn(text), ErrorWords.matches(text))
  }

  @Test
  fun aKlogHeaderWithOtherDigitsStillReachesTheRegex() {
    // Android's regex (ICU) reads `\d` as any decimal digit, the JVM's as ASCII only: the pass lets both through.
    assertTrue(ErrorWords.mayMatch("E\u0661\u0662\u0661\u0660 08:14:02.1 1 x"))
  }

  @Test
  fun mostKernelLinesNeverReachTheRegex() {
    val lines = KernelCorpus.lines().map { LogLine.parseDmesg(it).text }
    val reached = lines.count { ErrorWords.mayMatch(it) }
    assertTrue("$reached of ${lines.size} reach the regex", reached * 5 < lines.size)
  }

  @Test
  fun theNameOfWhatWasThrownIsAnErrorWord() {
    for (text in listOf(
      "onnxruntime.capi.onnxruntime_pybind11_state.RuntimeException: [ONNXRuntimeError] : 6 : RUNTIME_EXCEPTION",
      "ValueError: invalid literal for int() with base 10: 'x'",
      "Caused by: java.io.IOException: Broken pipe",
      "AttributeError",
    )) assertTrue(text, ErrorWords.matches(text))
    for (text in listOf("handler=OnErrorRetry attempts=3", "lastErrorTime=2026-12-07T16:31:42Z", "lastError: null", "{Code:200 LastError:<nil>}", "no kernel image")) assertFalse(text, ErrorWords.matches(text))
  }
}
