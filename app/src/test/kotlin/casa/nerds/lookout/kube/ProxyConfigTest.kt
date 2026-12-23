package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ProxyConfigTest {

  @Test
  fun readsTheThreeSchemesOfClientGo() {
    assertEquals(ProxyConfig(ProxyScheme.HTTP, "proxy.corp", 3128), ProxyConfig.parse("http://proxy.corp:3128"))
    assertEquals(ProxyConfig(ProxyScheme.HTTPS, "proxy.corp", 8443), ProxyConfig.parse("https://proxy.corp:8443/"))
    assertEquals(ProxyConfig(ProxyScheme.SOCKS5, "10.0.0.7", 1080), ProxyConfig.parse("socks5://10.0.0.7:1080"))
    assertEquals(ProxyConfig(ProxyScheme.SOCKS5, "bastion", 1080), ProxyConfig.parse("SOCKS5H://bastion:1080"))
  }

  @Test
  fun aSchemeHasItsPort() {
    assertEquals(80, ProxyConfig.parse("http://proxy.corp")?.port)
    assertEquals(443, ProxyConfig.parse("https://proxy.corp")?.port)
    assertEquals(1080, ProxyConfig.parse("socks5://proxy.corp")?.port)
  }

  @Test
  fun readsTheUserAndPasswordAsWritten() {
    val proxy = ProxyConfig.parse("http://jo%40corp:p%3Ass+w%2Fd@proxy.corp:3128")!!
    assertEquals("jo@corp", proxy.user)
    assertEquals("p:ss+w/d", proxy.password)
    assertEquals("alone", ProxyConfig.parse("socks5://alone@bastion")?.user)
    assertNull(ProxyConfig.parse("socks5://alone@bastion")?.password)
    assertNull(ProxyConfig.parse("socks5://bastion")?.user)
  }

  @Test
  fun readsAnIpv6Host() {
    val proxy = ProxyConfig.parse("socks5://[fd00::1]:1080")!!
    assertEquals("fd00::1", proxy.host)
    assertEquals("[fd00::1]:1080", proxy.address)
  }

  @Test
  fun refusesWhatIsNotAProxyUrl() {
    assertNull(ProxyConfig.parse("proxy.corp:3128"))
    assertNull(ProxyConfig.parse("socks4://proxy.corp:1080"))
    assertNull(ProxyConfig.parse("ftp://proxy.corp"))
    assertNull(ProxyConfig.parse("http://"))
    assertNull(ProxyConfig.parse("http://:3128"))
    assertNull(ProxyConfig.parse("not a url"))
    assertNull(ProxyConfig.parse("socks5://${"u".repeat(256)}:p@bastion"))
  }

  @Test
  fun aPortHasToExist() {
    assertEquals(65535, ProxyConfig.parse("http://proxy.corp:65535")?.port)
    assertNull(ProxyConfig.parse("http://proxy.corp:65536"))
    assertNull(ProxyConfig.parse("socks5://proxy.corp:80080"))
    assertEquals(80, ProxyConfig.parse("http://proxy.corp:0")?.port)
  }

  @Test
  fun neverPrintsThePassword() {
    val proxy = ProxyConfig.parse("https://jo:hunter2@proxy.corp:8443")!!
    assertEquals("https://jo:•••@proxy.corp:8443", proxy.shown)
    assertFalse("hunter2" in proxy.toString())
    assertEquals("socks5://jo@bastion:1080", ProxyConfig.parse("socks5://jo@bastion")?.shown)
    assertEquals("http://proxy.corp:3128", ProxyConfig.parse("http://proxy.corp:3128")?.shown)
  }
}
