package casa.nerds.lookout.intake

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The examples of RFC 9285. */
class Base45Test {
  @Test
  fun encodesTheExamplesOfTheRfc() {
    assertEquals("BB8", Base45.encode("AB".toByteArray()))
    assertEquals("%69 VD92EX0", Base45.encode("Hello!!".toByteArray()))
    assertEquals("UJCLQE7W581", Base45.encode("base-45".toByteArray()))
    assertEquals("", Base45.encode(ByteArray(0)))
  }

  @Test
  fun decodesTheExamplesOfTheRfc() {
    assertEquals("ietf!", Base45.decode("QED8WEX0")!!.decodeToString())
    assertEquals("Hello!!", Base45.decode("%69 VD92EX0")!!.decodeToString())
    assertArrayEquals(ByteArray(0), Base45.decode(""))
  }

  @Test
  fun everyByteComesBack() {
    val all = ByteArray(513) { it.toByte() }
    assertArrayEquals(all, Base45.decode(Base45.encode(all)))
  }

  @Test
  fun refusesWhatIsNotBase45() {
    // A letter outside the alphabet, a length no encoding gives, and values past what the bytes hold.
    assertNull(Base45.decode("bb8"))
    assertNull(Base45.decode("BB8B"))
    assertNull(Base45.decode("GGW"))
    assertNull(Base45.decode("::"))
  }
}
