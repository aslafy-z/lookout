package casa.nerds.lookout.ui.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CrashLineTest {
  private fun of(text: String) = crashLine(text.trimIndent().lines().map { LogLine.parse(it) })

  @Test
  fun theErrorIsToldNotTheHintAfterIt() =
    assertEquals(
      "Fatal: unable to create lock in backend: repository is already locked",
      of(
        """
        using parent snapshot 51e9b7d2
        Fatal: unable to create lock in backend: repository is already locked
        lock was created at 2026-12-05 03:00:14 (26h12m3s ago)
        the `unlock` command can be used to remove stale locks
        """
      ),
    )

  @Test
  fun theLastErrorOfSeveralIsTold() =
    assertEquals(
      "Caused by: java.net.ConnectException: Connection refused",
      of(
        """
        Exception in thread "main" java.lang.IllegalStateException: no database
            at shop.App.main(App.java:12)
        Caused by: java.net.ConnectException: Connection refused
            at shop.error.Db.open(Db.java:40)
            ... 3 more
        """
      ),
    )

  @Test
  fun aFrameIsToldWhenNothingElseIsAnError() = assertEquals("at shop.error.Db.open(Db.java:40)", of("starting\n    at shop.error.Db.open(Db.java:40)\nstopped"))

  @Test
  fun theLastLineIsToldWhenNoneIsAnError() = assertEquals("config.yaml: no such file", of("reading config\nconfig.yaml: no such file"))

  @Test
  fun aRunThatWroteNothingHasNone() = assertNull(crashLine(emptyList()))
}
