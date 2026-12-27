package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Test

class IpRangeTest {
  @Test
  fun anAddressIsInARangeByItsFirstBits() {
    assertEquals(true, IpRange.holds("10.0.0.0/8", "10.244.0.7"))
    assertEquals(false, IpRange.holds("10.244.0.8/29", "10.244.0.7"))
    assertEquals(true, IpRange.holds("0.0.0.0/0", "192.0.2.1"))
    assertEquals("a range without a length is one address", true, IpRange.holds("192.0.2.1", "192.0.2.1"))
    assertEquals(true, IpRange.holds("2001:db8::/32", "2001:db8:0:1::7"))
    assertEquals(false, IpRange.holds("2001:db8::/32", "2001:db9::1"))
    assertEquals(true, IpRange.holds("::/0", "fd00::1"))
    assertEquals("the other family", false, IpRange.holds("0.0.0.0/0", "fd00::1"))
  }

  @Test
  fun anAddressIsBetweenTwoOthersOrOneOfThem() {
    listOf("192.0.2.9" to false, "192.0.2.10" to true, "192.0.2.200" to true, "192.0.2.201" to false, "fd00::1" to false, "web" to null).forEach { (ip, inside) ->
      assertEquals(ip, inside, IpRange.between("192.0.2.10", "192.0.2.200", ip))
    }
    assertEquals(true, IpRange.between("fd00::a", "fd00::1:0", "fd00::ff"))
    assertEquals(null, IpRange.between("192.0.2.10", "192.0.2", "192.0.2.11"))
  }

  @Test
  fun oneAddressWrittenTwoWaysIsTheSame() {
    assertEquals(true, IpRange.same("2001:db8::5", "2001:db8:0:0::5"))
    assertEquals(true, IpRange.same("10.0.0.7", "10.0.0.7"))
    listOf("2001:db8::5" to "2001:db8::6", "2001:db8::5" to "2001:db8::/32", "2001:db8::5" to "10.0.0.7", "10.0.0.7" to "10.0.0", "2001:db8::5" to "2001:db8:").forEach { (a, b) -> assertEquals("$a and $b", false, IpRange.same(a, b)) }
  }

  @Test
  fun anIpv4AddressAServerOfBothFamiliesLogsIsReadAsSuch() {
    listOf("::ffff:10.0.0.7" to "10.0.0.7", "::ffff:10.0.0.7:8080" to "10.0.0.7:8080", "[::ffff:10.0.0.7]:8080" to "[10.0.0.7]:8080", "::ffff:a00:7" to "::ffff:a00:7", "fd00::5" to "fd00::5", "fd00::ffff:10.0.0.7" to "fd00::ffff:10.0.0.7", "web" to "web").forEach { (typed, plain) ->
      assertEquals(plain, IpRange.plain(typed))
    }
  }

  @Test
  fun whatIsNoAddressIsNotTold() {
    listOf("shop" to "10.0.0.1", "10.0.0.0/40" to "10.0.0.1", "10.0.0/8" to "10.0.0.1", "10.0.0.0/8" to "10.0.0.256", "1::2::3/8" to "1::2", "2001:db8/32" to "2001:db8::1").forEach { (range, ip) ->
      assertEquals("$range holds $ip", null, IpRange.holds(range, ip))
    }
  }
}
