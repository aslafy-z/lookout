package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PortForwardChannelTest {

  @Test
  fun theRequestNamesEachPort() {
    assertEquals("/api/v1/namespaces/media/pods/web-1/portforward?ports=8080", PortForwardChannel.path("media", "web-1", listOf(8080)))
    assertEquals("/api/v1/namespaces/my%20ns/pods/web-1/portforward?ports=80&ports=443", PortForwardChannel.path("my ns", "web-1", listOf(80, 443)))
  }

  @Test
  fun eachPortHasADataAndAnErrorChannel() {
    assertEquals(0, PortForwardChannel.dataChannel(0))
    assertEquals(1, PortForwardChannel.errorChannel(0))
    assertEquals(2, PortForwardChannel.dataChannel(1))
    assertEquals(3, PortForwardChannel.errorChannel(1))
  }

  @Test
  fun dataIsFramedWithItsChannelByte() {
    assertArrayEquals(byteArrayOf(0, 'G'.code.toByte(), 'E'.code.toByte(), 'T'.code.toByte()), PortForwardChannel.frame(0, "GET".toByteArray()))
    assertArrayEquals(byteArrayOf(2, 1), PortForwardChannel.frame(1, byteArrayOf(1)))
  }

  @Test
  fun thePortHeaderIsLittleEndian() {
    // 8080 is 0x1f90.
    assertArrayEquals(byteArrayOf(0, 0x90.toByte(), 0x1f), PortForwardChannel.header(0, 8080))
    assertArrayEquals(byteArrayOf(1, 80, 0), PortForwardChannel.header(1, 80))
  }

  @Test
  fun theReaderDropsThePortHeaderOfEachChannelThenPassesData() {
    val reader = PortForwardReader(8080)
    assertNull(reader.read(PortForwardChannel.header(0, 8080)))
    assertNull(reader.read(PortForwardChannel.header(1, 8080)))
    val data = reader.read(ExecChannel.frame(0, "HTTP/1.1 200 OK\r\n".toByteArray())) as ForwardFrame.Data
    assertEquals("HTTP/1.1 200 OK\r\n", data.bytes.decodeToString())
    // Bytes that look like a header are data once the header was read.
    val more = reader.read(PortForwardChannel.header(0, 8080)) as ForwardFrame.Data
    assertArrayEquals(byteArrayOf(0x90.toByte(), 0x1f), more.bytes)
  }

  @Test
  fun aHeaderInTheSameMessageAsDataOrCutInTwoIsStillDropped() {
    val joined = PortForwardReader(8080)
    val data = joined.read(PortForwardChannel.header(0, 8080) + "hello".toByteArray()) as ForwardFrame.Data
    assertEquals("hello", data.bytes.decodeToString())

    val cut = PortForwardReader(8080)
    assertNull(cut.read(byteArrayOf(0, 0x90.toByte())))
    val rest = cut.read(byteArrayOf(0, 0x1f, 'h'.code.toByte(), 'i'.code.toByte())) as ForwardFrame.Data
    assertEquals("hi", rest.bytes.decodeToString())
  }

  @Test
  fun theErrorChannelCarriesWhyTheForwardFailed() {
    val reader = PortForwardReader(8080)
    assertNull(reader.read(PortForwardChannel.header(1, 8080)))
    val said = "failed to connect to localhost:8080 inside namespace: connection refused\n"
    assertEquals(ForwardFrame.Error(raw(said.trim())), reader.read(ExecChannel.frame(1, said.toByteArray())))
  }

  @Test
  fun aHeaderNamingAnotherPortIsAnError() {
    assertEquals("The node opened port 9090, not port 8080", (PortForwardReader(8080).read(PortForwardChannel.header(0, 9090)) as ForwardFrame.Error).message.en())
  }

  @Test
  fun emptyMessagesAndChannelsOfOtherPortsCarryNothing() {
    val reader = PortForwardReader(8080)
    assertNull(reader.read(ByteArray(0)))
    assertNull(reader.read(byteArrayOf(0)))
    assertNull(reader.read(ExecChannel.frame(2, "other".toByteArray())))
  }
}
