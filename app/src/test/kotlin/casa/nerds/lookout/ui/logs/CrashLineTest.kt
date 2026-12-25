package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.testing.FakeServer
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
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
  fun aPythonExceptionIsToldWhateverItsName() {
    val traceback =
      """
      Traceback (most recent call last):
        File "/app/manage.py", line 22, in <module>
          main()
      django.core.exceptions.ImproperlyConfigured: The SECRET_KEY setting must not be empty.
      """
    val cause = "django.core.exceptions.ImproperlyConfigured: The SECRET_KEY setting must not be empty."
    assertEquals(cause, of(traceback))
    assertEquals("a line after it", cause, of(traceback.trimIndent() + "\nWorker exiting (pid: 7)"))
  }

  @Test
  fun aGoPanicIsToldNotItsFrames() =
    assertEquals(
      "panic: runtime error: invalid memory address or nil pointer dereference",
      of(
        """
        panic: runtime error: invalid memory address or nil pointer dereference
        [signal SIGSEGV: segmentation violation code=0x1 addr=0x0 pc=0x4a2b3c]

        goroutine 1 [running]:
        k8s.io/apimachinery/pkg/util/runtime.HandleCrash({0x0, 0x0, 0x0?})
        \t/go/pkg/mod/k8s.io/apimachinery/pkg/util/runtime/runtime.go:56 +0xcd
        panic({0x1a2b3c0?, 0x2d4e5f0?})
        \t/usr/local/go/src/runtime/panic.go:785 +0x132
        main.(*Server).error(0xc000012345)
        \t/src/main.go:40 +0x1d
        created by main.run in goroutine 1
        exit status 2
        """
          .replace("\\t", "    ")
      ),
    )

  @Test
  fun theLastWordsWinOverAnOlderErrorWhenTheyTellAFailure() {
    assertEquals("failed to listen on :8080: bind: address already in use", of("ERROR cache warmup skipped\nlistening on :9090\nfailed to listen on :8080: bind: address already in use"))
    assertEquals("cannot open /data/db: permission denied", of("sync done, error=nil\ncannot open /data/db: permission denied"))
  }

  @Test
  fun aFieldWithoutErrorIsNone() = assertEquals("shutting down", of("sync done, error=nil\nshutting down"))

  @Test
  fun aFrameIsNeverTold() = assertEquals("stopped", of("starting\n    at shop.error.Db.open(Db.java:40)\nstopped"))

  @Test
  fun theLastLineIsToldWhenNoneIsAnError() = assertEquals("config.yaml: no such file", of("reading config\nconfig.yaml: no such file"))

  @Test
  fun aRunThatWroteNothingHasNone() = assertNull(crashLine(emptyList()))

  @Test
  fun theLogOfARunThatGoesOnSaysNothingOfTheOneBefore() = runTest {
    val server = FakeServer()
    server.dispatcher = { request ->
      if (request.url.queryParameter("previous") == "true") MockResponse(code = 400, body = """{"kind":"Status","code":400,"message":"previous terminated container \"app\" in pod \"web-1\" not found"}""")
      else MockResponse(body = "listening on :8080")
    }
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    assertEquals("listening on :8080", kube.crashLine("shop", "web-1", "app", previous = true))
    assertNull(kube.crashLine("shop", "web-1", "app", previous = true, only = true))
  }
}
