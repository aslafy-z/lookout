package casa.nerds.lookout.ui.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StructuredLogTest {

  @Test
  fun readsJson() {
    val s = StructuredLog.parse("""{"level":"error","ts":"2026-12-04T10:00:05Z","msg":"lost leader","member":"polaris","term":23}""")!!
    assertEquals("ERROR  lost leader  member=polaris term=23", s.render())
    assertTrue(s.severe)
  }

  @Test
  fun readsLogfmt() {
    val s = StructuredLog.parse("""time=2026-12-04T10:00:05Z level=warn msg="disk \"sda\" slow" dev=sda ms=420""")!!
    assertEquals("WARN  disk \"sda\" slow  dev=sda ms=420", s.render())
    assertEquals(false, s.severe)
  }

  @Test
  fun aNameTakenOnceLeavesTheOthersAsFields() {
    fun json(text: String) = StructuredLog.parse(text)!!.render()
    assertEquals("INFO  webhook received  event=push", json("""{"level":"info","msg":"webhook received","event":"push"}"""))
    assertEquals("failed  message=disk full", json("""{"msg":"failed","message":"disk full"}"""))
    assertEquals("WARN  slow  severity=3", json("""{"level":"warn","severity":"3","msg":"slow"}"""))
    assertEquals("push", json("""{"event":"push"}"""))
    assertEquals("INFO  done  event=sync", StructuredLog.parse("level=info msg=done event=sync")!!.render())
    assertEquals("as a log store reads it apart", listOf("event" to "push"), StructuredLog.ofFields("webhook received", listOf("level" to "info", "ts" to "2026-12-04T10:00:05Z", "event" to "push")).fields)
  }

  @Test
  fun onlyTheTimeOfTheLineIsLeftOut() {
    fun fields(text: String) = StructuredLog.parse(text)!!.fields.map { it.first }
    assertEquals(listOf("date"), fields("""{"msg":"import done","date":"2026-12-01"}"""))
    assertEquals(listOf("date"), fields("""{"ts":1.7664e+09,"msg":"import done","date":"2026-12-01 10:00:05"}"""))
    for (time in listOf("\"2026-12-01T10:00:05.123Z\"", "\"10:00:05\"", "1766400000", "1766400000.123", "1766400000000")) assertEquals(time, emptyList<String>(), fields("""{"time":$time,"msg":"x"}"""))
    assertEquals(listOf("t"), fields("""{"msg":"x","t":12}"""))
  }

  @Test
  fun aLineWithNothingToReadStaysAsWritten() {
    for (text in listOf("{}", """{"level":"info","ts":1766400000}""", """{"msg":null}""", """{"msg":""}""", "level=info msg=")) assertNull(text, StructuredLog.parse(text))
    val s = StructuredLog.parse("""{"msg":null,"message":"disk full","err":null}""")!!
    assertEquals("disk full  err=null", s.render())
  }

  @Test
  fun leavesPlainTextAlone() {
    assertNull(StructuredLog.parse("CUDA error: no kernel image is available"))
    assertNull(StructuredLog.parse("set a=1 and b=2 in the config"))
    assertNull(StructuredLog.parse("{not json"))
  }

  @Test
  fun levelMakesALineAnError() {
    val line = StructuredLog.apply(LogLine("10:00:05", """level=error msg="sync failed""""))
    assertTrue(line.isError)
    assertEquals("sync failed", line.text)
    assertEquals("error", line.level)
  }

  /** pino and bunyan write their levels as numbers. */
  @Test
  fun aNumberedLevelIsReadAsItsWord() {
    val line = StructuredLog.apply(LogLine("10:00:05", """{"level":50,"time":1766400000000,"pid":1,"msg":"connect ECONNREFUSED 192.0.2.10:5432"}"""))
    assertTrue(line.severe)
    assertEquals("error", line.level)
    assertEquals("fatal", StructuredLog.parse("""{"level":60,"msg":"gone"}""")!!.level)
    assertEquals(false, StructuredLog.parse("""{"level":30,"msg":"ready"}""")!!.severe)
    assertTrue("as a log store reads it apart", StructuredLog.ofFields("gone", listOf("level" to "50")).severe)
    for (level in listOf("pani", "ftl", "SEVERE", "emerg")) assertTrue(level, Structured(level, null, emptyList()).severe)
  }

  @Test
  fun aValueKeepsItsEscapes() {
    val s = StructuredLog.parse("""level=info msg="say \"hi\" now" path="C:\\x" empty="" n=1""")!!
    assertEquals("""say "hi" now""", s.message)
    assertEquals(listOf("path", "empty", "n"), s.fields.map { it.first })
    assertNull("two spaces are no logfmt", StructuredLog.parse("level=info  msg=x"))
    assertNull("a word at the end", StructuredLog.parse("level=info msg=x done"))
  }

  @Test
  fun aVeryLongValueIsShownAsWritten() {
    for (n in listOf(33_000, 200_000)) {
      val line = LogLine("10:00:05", "level=error msg=\"" + "x".repeat(n) + "\"")
      assertTrue(StructuredLog.apply(line) === line)
    }
    assertEquals(20_000, StructuredLog.parse("level=error msg=\"" + "x".repeat(20_000) + "\"")!!.message!!.length)
    assertEquals(1_000, StructuredLog.parse("level=error msg=\"" + "\\\"".repeat(1_000) + "\"")!!.message!!.length)
  }

  /** Without the bound, each of these takes seconds: the word is searched from each of its characters. */
  @Test(timeout = 2_000)
  fun aVeryLongWordCostsItsLengthOnly() {
    val word = "a".repeat(31_000)
    repeat(5) {
      assertNull(StructuredLog.parse(word))
      assertNull(StructuredLog.parse("level=info $word"))
      assertNull(StructuredLog.parse("level=info msg=x $word"))
    }
  }
}
