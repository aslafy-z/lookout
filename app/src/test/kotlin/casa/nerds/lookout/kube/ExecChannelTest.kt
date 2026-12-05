package casa.nerds.lookout.kube

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExecChannelTest {

  @Test
  fun framesPutTheChannelFirst() {
    assertArrayEquals(byteArrayOf(0, 'l'.code.toByte(), 's'.code.toByte(), '\n'.code.toByte()), ExecChannel.frame(ExecChannel.STDIN, "ls\n".toByteArray()))
    assertArrayEquals(byteArrayOf(2), ExecChannel.frame(ExecChannel.STDERR, ByteArray(0)))
  }

  @Test
  fun unframeSplitsChannelAndPayload() {
    val (channel, data) = ExecChannel.unframe(ExecChannel.frame(ExecChannel.STDOUT, "héllo".toByteArray()))!!
    assertEquals(ExecChannel.STDOUT, channel)
    assertEquals("héllo", data.decodeToString())
    assertEquals(255, ExecChannel.unframe(byteArrayOf(-1, 0))!!.first)
    assertEquals(0, ExecChannel.unframe(byteArrayOf(3))!!.second.size)
    assertNull(ExecChannel.unframe(ByteArray(0)))
  }

  @Test
  fun closeNamesTheChannelOnChannel255() {
    assertArrayEquals(byteArrayOf(255.toByte(), 0), ExecChannel.close(ExecChannel.STDIN))
  }

  @Test
  fun resizeIsJsonOnChannelFour() {
    val (channel, data) = ExecChannel.unframe(ExecChannel.resize(columns = 80, rows = 24))!!
    assertEquals(ExecChannel.RESIZE, channel)
    assertEquals("""{"Width":80,"Height":24}""", data.decodeToString())
  }

  @Test
  fun successIsExitZero() {
    assertEquals(ExecStatus.Success, ExecChannel.parseStatus("""{"metadata":{},"status":"Success"}"""))
  }

  @Test
  fun aNonZeroExitCarriesItsCodeInACause() {
    val status =
      """{"metadata":{},"status":"Failure","message":"command terminated with non-zero exit code: exit status 3","reason":"NonZeroExitCode",""" +
        """"details":{"causes":[{"reason":"ExitCode","message":"3"}]}}"""
    assertEquals(ExecStatus.Exit(3), ExecChannel.parseStatus(status))
  }

  @Test
  fun aFailureWithoutACodeKeepsItsMessage() {
    val status = """{"status":"Failure","message":"exec: \"bash\": executable file not found","reason":"InternalError","code":500}"""
    assertEquals(ExecStatus.Failure("exec: \"bash\": executable file not found"), ExecChannel.parseStatus(status))
    assertEquals(ExecStatus.Failure("NonZeroExitCode"), ExecChannel.parseStatus("""{"status":"Failure","reason":"NonZeroExitCode"}"""))
  }

  @Test
  fun whatIsNotAStatusIsAFailureInItsOwnWords() {
    assertEquals(ExecStatus.Failure("container not found"), ExecChannel.parseStatus("container not found\n"))
  }
}
