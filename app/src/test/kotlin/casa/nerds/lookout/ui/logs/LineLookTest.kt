package casa.nerds.lookout.ui.logs

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LineLookTest {
  private val at = Instant.parse("2026-12-10T08:14:02.118Z")

  private fun line(text: String, instant: Instant? = at, source: String? = "checkout-7d9f8c6b5-jclkh", container: String? = "app", time: String? = "08:14:02") =
    LogLine(time, text, instant, source = source, container = container)

  private fun looks(vararg lines: LogLine, filter: String = "", runKey: ((LogLine) -> Any?)? = { it.source }) = LineLooks.of(lines.toList(), filter, runKey)

  private fun shown(l: LogLine, look: LineLook) = look.shown(l.text)

  @Test
  fun anEnvoyStampThatRepeatsTheLineTimeIsHidden() {
    val l = line("[2026-12-10T08:14:02.117Z] \"GET /api/cart HTTP/1.1\" 200")
    assertEquals("\"GET /api/cart HTTP/1.1\" 200", shown(l, looks(l).single()))
  }

  @Test
  fun aPlainIsoStampWithAnOffsetIsHiddenWithinTwoSeconds() {
    val near = line("2026-12-10T09:14:03.900+01:00 INFO ready")
    assertEquals("INFO ready", shown(near, looks(near).single()))
    // Three seconds off: another time than the line's, kept.
    val far = line("2026-12-10T08:14:05.200Z ready")
    assertEquals(far.text, shown(far, looks(far).single()))
  }

  @Test
  fun aStampWithoutAZoneOrALineWithoutAnInstantStays() {
    val local = line("2026-12-10 08:14:02,118 INFO ready")
    assertEquals(local.text, shown(local, looks(local).single()))
    val untimed = line("[2026-12-10T08:14:02.118Z] ready", instant = null)
    assertEquals(untimed.text, shown(untimed, looks(untimed).single()))
  }

  @Test
  fun aKlogHeaderGivesWayToItsLevelLetter() {
    val l = line("W1210 08:14:02.118123       1 controller.go:88] lease lost")
    val look = looks(l).single()
    assertEquals("W controller.go:88] lease lost", shown(l, look))
    assertEquals(0..0, look.level)
    assertEquals(LevelTone.WARN, look.tone)
    // Its time is UTC, as the cluster writes it: another day is not this line's time.
    val other = line("I1209 08:14:02.118123       1 controller.go:88] synced")
    assertEquals(other.text, shown(other, looks(other).single()))
  }

  @Test
  fun aKlogErrorIsAnErrorLine() {
    assertTrue(line("E1210 08:14:02.118123       1 controller.go:88] sync failed").isError)
    assertTrue(line("F1210 08:14:02.118123       1 main.go:12] cannot start").isError)
    assertFalse(line("I1210 08:14:02.118123       1 main.go:12] started").isError)
  }

  @Test
  fun theFilterKeepsTheStampWhenItMatchesOnlyThere() {
    val l = line("[2026-12-10T08:14:02.117Z] \"GET /api/cart HTTP/1.1\" 200")
    assertEquals(l.text, shown(l, looks(l, filter = "08:14:02.117").single()))
    val elsewhere = looks(l, filter = "cart").single()
    assertEquals("\"GET /api/cart HTTP/1.1\" 200", shown(l, elsewhere))
    assertEquals(10, elsewhere.match)
    // A regex reads the same way.
    assertEquals(l.text, shown(l, looks(l, filter = "T08:1\\d").single()))
    // A match in the stamp and in what shows: the stamp stays out.
    val klog = line("I1210 08:14:02.118123       1 cart.go:88] cache miss for cart:4412")
    assertEquals("I cart.go:88] cache miss for cart:4412", shown(klog, looks(klog, filter = "12").single()))
  }

  @Test
  fun levelWordsAreFoundAtTheStartOrAsALevelField() {
    fun tone(text: String) = looks(line(text)).single().tone
    assertEquals(LevelTone.QUIET, tone("INFO  job 4409 done"))
    assertEquals(LevelTone.QUIET, tone("DEBUG fetched 2400 documents"))
    assertEquals(LevelTone.WARN, tone("WARN  job 4412 slow"))
    assertEquals(LevelTone.WARN, tone("[WARNING] disk at 91%"))
    assertEquals(LevelTone.ERROR, tone("ERROR job 4411 failed"))
    assertEquals(LevelTone.ERROR, tone("time=x level=fatal msg=boom"))
    assertEquals(LevelTone.QUIET, tone("INF listening"))
    assertNull(tone("INFORMATIONAL is not a level"))
    assertNull(tone("handled GET /api/cart"))
    val look = looks(line("WARN  slow")).single()
    assertEquals(0..3, look.level)
  }

  @Test
  fun aLevelWordItDoesNotKnowTakesTheLineInk() {
    assertEquals(LevelTone.QUIET, toneOf("Information"))
    assertEquals(LevelTone.QUIET, toneOf("30"))
    assertEquals(LevelTone.WARN, toneOf("40"))
    assertEquals(LevelTone.ERROR, toneOf("severe"))
    assertNull(toneOf("audit"))
  }

  @Test
  fun aRunStartsWithANewSourceAMarkerOrAMinute() {
    val a = line("one", source = "a")
    val a2 = line("two", source = "a")
    val b = line("three", source = "b")
    val marker = LogMarker.line("a", LogMarker.Joined, at).copy(time = "08:14:02")
    val a3 = line("four", source = "a")
    val nextMinute = line("five", source = "a", time = "08:15:00")
    val l = looks(a, a2, b, marker, a3, nextMinute)
    assertEquals(listOf(true, false, true, true, true, false), l.map { it.runStart })
    assertEquals(listOf(true, false, false, false, false, true), l.map { it.newMinute })
  }

  @Test
  fun anErrorBlockRunsThroughWhatItsSourceWroteWithIt() {
    val t = at
    val err = line("ERROR job 4411 failed", instant = t)
    val other = line("INFO job 4410 done", instant = t.plusMillis(1), source = "b")
    val frame = line("  File \"/app/worker/jobs.py\", line 212, in run", instant = t.plusMillis(2))
    val closing = line("AttributeError: 'NoneType' object has no attribute 'total'", instant = t.plusMillis(3))
    val later = line("INFO worker ready", instant = t.plusSeconds(2))
    val l = looks(err, other, frame, closing, later)
    assertEquals(listOf(true, false, true, true, false), l.map { it.block })
    assertEquals(listOf(false, false, false, true, false), l.map { it.closing })
    assertEquals(listOf(true, false, false, false, false), l.map { it.error })
  }

  @Test
  fun aBlockEndsTwentyMillisecondsAfterItsErrorWhateverTheSourceWritesAfter() {
    val err = line("ERROR upstream reset", instant = at)
    val fast = (1..5).map { line("GET /api/cart 200", instant = at.plusMillis(it * 8L)) }
    assertEquals(listOf(true, true, true, false, false, false), looks(err, *fast.toTypedArray()).map { it.block })
  }

  @Test
  fun whatALineShowsOfItselfIsReadOnce() {
    val l = line("WARN slow")
    val read = HashMap<LogLine, LineLook>()
    LineLooks.of(listOf(l), "", null, read)
    val kept = read.getValue(l)
    LineLooks.of(listOf(l, line("INFO next")), "", null, read)
    assertTrue(kept === read.getValue(l))
  }

  @Test
  fun anErrorInsideItsSourcesBlockIsNotMarkedAgain() {
    val err = line("ERROR job 4411 failed", instant = at)
    val traceback = line("Traceback (most recent call last):", instant = at.plusMillis(1))
    val l = looks(err, traceback)
    assertEquals(listOf(true, false), l.map { it.error })
    assertEquals(listOf(true, true), l.map { it.block })
  }

  @Test
  fun anErrorLineCarriesItsBlockOn() {
    val err = line("ERROR job 4411 failed", instant = at)
    val traceback = line("Traceback (most recent call last):", instant = at.plusMillis(10))
    val frame = line("  File \"/app/worker/jobs.py\", line 212, in run", instant = at.plusMillis(25))
    val l = looks(err, traceback, frame)
    assertEquals(listOf(true, true, true), l.map { it.block })
    assertEquals(listOf(true, false, false), l.map { it.error })
  }

  @Test
  fun everyMatchOfTheFilterIsFoundInWhatShows() {
    val l = line("[2026-12-10T08:14:02.117Z] GET /api/cart then /api/cart again")
    val look = looks(l, filter = "cart").single()
    val shown = shown(l, look)
    assertEquals(listOf("cart", "cart"), look.matches.map { shown.substring(it) })
    // A regex, in any case; nothing in the stamp left out.
    val regex = looks(l, filter = "API/\\w+").single()
    assertEquals(listOf("api/cart", "api/cart"), regex.matches.map { shown.substring(it) })
    // A match across a break place is one range of the text drawn, the break inside it.
    val text = "outbound|8080|checkout"
    val broken = LineBreaks.insert(text)
    val drawn = LineBreaks.range(broken, text.indexOf("8080|check") until text.indexOf("8080|check") + "8080|check".length)
    assertEquals("8080|\u200Bcheck", broken.substring(drawn.first, drawn.last + 1))
  }

  @Test
  fun aJavaCauseClosesABlockToo() {
    val err = line("Exception in thread \"main\" java.lang.IllegalStateException: no config", instant = at)
    val frame = line("\tat shop.Main.main(Main.java:12)", instant = at)
    val cause = line("Caused by: java.io.FileNotFoundException: /etc/shop.yaml", instant = at)
    assertEquals(listOf(false, false, true), looks(err, frame, cause).map { it.closing })
  }

  @Test
  fun breakPointsComeAfterPunctuationAndCopiesDropThem() {
    val text = "inbound|8080||,a/b c, d&e;f"
    val broken = LineBreaks.insert(text)
    // Not inside a run of punctuation, nor before a space, which breaks already.
    assertEquals("inbound|​8080||,​a/​b c, d&​e;​f", broken)
    assertEquals(text, LineBreaks.strip(broken))
    assertEquals("no break here", LineBreaks.insert("no break here"))
    assertEquals("1,234,567 rows", LineBreaks.insert("1,234,567 rows"))
    // A dot breaks between letters, never inside a number.
    assertEquals("checkout.\u200Bshop.\u200Bsvc 18.40 v1.2", LineBreaks.insert("checkout.shop.svc 18.40 v1.2"))
    // A filter's match keeps its place in the text drawn.
    assertEquals(broken.indexOf('8'), LineBreaks.at(broken, text.indexOf('8')))
    assertEquals(broken.indexOf('f'), LineBreaks.at(broken, text.indexOf('f')))
  }

  @Test
  fun breakPointsKeepTheStylesOnTheirCharacters() {
    val red = SpanStyle(color = Color.Red)
    val styled = AnnotatedString("a/b/cd", spanStyles = listOf(AnnotatedString.Range(red, 4, 6)))
    val broken = LineBreaks.insert(styled)
    assertEquals("a/​b/​cd", broken.text)
    val span = broken.spanStyles.single()
    assertEquals("cd", broken.text.substring(span.start, span.end))
  }

  @Test
  fun theNameGoesInlineWhileItLeavesTheMessageEnough() {
    // A phone at font 1.0: 52 characters, `:03 ` before the message.
    assertTrue(nameInline(rowChars = 52, prefixChars = 4, nameChars = "jclkh/app".length))
    assertTrue(nameInline(rowChars = 52, prefixChars = 4, nameChars = "jclkh/istio-proxy".length))
    // Font 2.0: 26 characters; half the row is the rule there.
    assertTrue(nameInline(rowChars = 26, prefixChars = 4, nameChars = "h2k9x".length))
    assertFalse(nameInline(rowChars = 26, prefixChars = 4, nameChars = "jclkh/app".length))
    // 24 characters are enough on a wide row.
    assertFalse(nameInline(rowChars = 52, prefixChars = 10, nameChars = 17))
  }

  @Test
  fun theFullTimeShowsWhereARowHoldsEnough() {
    assertFalse(fullTime(rowChars = 52))
    assertFalse(fullTime(rowChars = 71))
    assertTrue(fullTime(rowChars = 72))
    assertTrue(fullTime(rowChars = 117))
  }

  @Test
  fun theTimeColumnIsASecondOrTheLongestFullTime() {
    assertEquals(3, timeColumnChars(full = false, longest = 8))
    assertEquals(14, timeColumnChars(full = true, longest = 14))
    assertEquals(0, timeColumnChars(full = true, longest = 0))
    assertEquals(0, timeColumnChars(full = false, longest = 0))
    val line = LogLine("08:14:03", "a")
    assertEquals(":03", LineFrame(7f, 52, full = false, timeChars = 3).time(line))
    assertEquals("08:14:03      ", LineFrame(7f, 117, full = true, timeChars = 14).time(line))
    assertEquals("   ", LineFrame(7f, 52, full = false, timeChars = 3).time(LogLine(null, "b")))
    assertEquals(4, LineFrame(7f, 52, full = false, timeChars = 3).prefixChars)
  }

  @Test
  fun aLongLineFoldsUntilOpenedOrUntilTheFilterMatchesPastItsFold() {
    assertTrue(folds(opened = null, longer = true, whole = false, matchPastFold = false))
    assertFalse(folds(opened = null, longer = false, whole = false, matchPastFold = false))
    assertFalse(folds(opened = true, longer = true, whole = false, matchPastFold = false))
    // An error line and its block show whole.
    assertFalse(folds(opened = null, longer = true, whole = true, matchPastFold = false))
    // The filter's match past the third row opens it, and a tap folds it again.
    assertFalse(folds(opened = null, longer = true, whole = false, matchPastFold = true))
    assertTrue(folds(opened = false, longer = true, whole = false, matchPastFold = true))
  }

  @Test
  fun aLineTheFilterOpenedFoldsAgainOnceClearedUnlessTheReaderOpenedIt() {
    // Matched past its fold: open.
    assertFalse(folds(opened = null, longer = true, whole = false, matchPastFold = true))
    // The filter cleared: no match, folded again.
    assertTrue(folds(opened = null, longer = true, whole = false, matchPastFold = false))
    // Opened by hand: open whatever the filter.
    assertFalse(folds(opened = true, longer = true, whole = false, matchPastFold = false))
  }

  @Test
  fun theReaderWorksOutTheLooksOfTheLinesShown() {
    val lines = listOf(line("INFO one"), line("ERROR two"), line("INFO three", source = "b"))
    val view = LogReader().view(lines, filter = "", raw = false, errorsOnly = true, runKey = { it.source })
    assertEquals(1, view.looks.size)
    assertEquals(LevelTone.ERROR, view.looks.single().tone)
    assertTrue(view.looks.single().runStart)
  }
}
