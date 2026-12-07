package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HostUrlTest {

  @Test
  fun aHostOpensOnItsSchemeWithoutTheDefaultPort() {
    assertEquals("https://tv.lab.example.com", HostUrl.of("tv.lab.example.com", https = true))
    assertEquals("https://tv.lab.example.com", HostUrl.of("tv.lab.example.com", https = true, port = 443))
    assertEquals("http://tv.lab.example.com", HostUrl.of("tv.lab.example.com", https = false, port = 80))
    assertEquals("https://tv.lab.example.com:8443", HostUrl.of("tv.lab.example.com", https = true, port = 8443))
    assertEquals("http://192.168.0.240:8096", HostUrl.of("192.168.0.240", https = false, port = 8096))
  }

  @Test
  fun aPathFollowsTheHostUnlessItIsTheRoot() {
    assertEquals("http://tv.lab", HostUrl.of("tv.lab", https = false, path = "/"))
    assertEquals("http://tv.lab/api/v1", HostUrl.of("tv.lab", https = false, path = "/api/v1"))
    assertEquals("http://tv.lab", HostUrl.of("tv.lab", https = false, path = null))
  }

  @Test
  fun aPathWrittenAsAPatternIsLeftOut() {
    assertEquals("http://tv.lab", HostUrl.of("tv.lab", https = false, path = "/api(/|$)(.*)"))
    assertEquals("http://tv.lab", HostUrl.of("tv.lab", https = false, path = "api"))
  }

  @Test
  fun aWildcardOrNoHostDoesNotOpen() {
    assertNull(HostUrl.of("*.example.com", https = true))
    assertNull(HostUrl.of("*", https = true))
    assertNull(HostUrl.of("", https = true))
    assertNull(HostUrl.of("tv lab/x", https = true))
  }

  @Test
  fun anIpv6AddressGoesInBrackets() {
    assertEquals("http://[2001:db8::1]:8080", HostUrl.of("2001:db8::1", https = false, port = 8080))
  }

  @Test
  fun anIngressHostIsHttpsWhenATlsSectionCoversIt() {
    val tls = listOf(listOf("tv.lab", "*.apps.lab"))
    assertEquals("https://tv.lab", HostUrl.ingress("tv.lab", "/", tls))
    assertEquals("https://TV.lab/web", HostUrl.ingress("TV.lab", "/web", tls))
    assertEquals("https://a.apps.lab", HostUrl.ingress("a.apps.lab", null, tls))
    assertEquals("http://photos.lab/api", HostUrl.ingress("photos.lab", "/api", tls))
    assertEquals("http://tv.lab", HostUrl.ingress("tv.lab", "/", emptyList()))
  }

  @Test
  fun aTlsSectionWithoutHostsCoversEveryHost() {
    assertEquals("https://photos.lab", HostUrl.ingress("photos.lab", "/", listOf(emptyList())))
  }

  @Test
  fun anIngressRuleWithoutAHostOrWithAWildcardDoesNotOpen() {
    assertNull(HostUrl.ingress(null, "/", emptyList()))
    assertNull(HostUrl.ingress("*.apps.lab", "/", listOf(listOf("*.apps.lab"))))
  }

  @Test
  fun aRouteTakesTheSchemeAndPortOfItsListener() {
    val http = GatewayListener(port = 80, https = false, hostname = null)
    val https = GatewayListener(port = 443, https = true, hostname = "*.lab.example.com")
    val admin = GatewayListener(port = 8443, https = true, hostname = "admin.lab.example.com")
    assertEquals("http://tv.lab.example.com", HostUrl.route("tv.lab.example.com", listOf(http)))
    assertEquals("https://tv.lab.example.com", HostUrl.route("tv.lab.example.com", listOf(http, https, admin)))
    assertEquals("https://admin.lab.example.com:8443", HostUrl.route("admin.lab.example.com", listOf(admin)))
    assertEquals("http://other.example.org", HostUrl.route("other.example.org", listOf(http, https, admin)))
    assertEquals("http://tv.lab.example.com:8080", HostUrl.route("tv.lab.example.com", listOf(GatewayListener(8080, false, null))))
  }

  @Test
  fun aRouteWithoutAKnownListenerIsHttps() {
    assertEquals("https://tv.lab.example.com", HostUrl.route("tv.lab.example.com", emptyList()))
    // No listener of the gateway serves that name: nothing is known of how it is reached.
    assertEquals("https://tv.lab.example.com", HostUrl.route("tv.lab.example.com", listOf(GatewayListener(8443, false, "admin.lab.example.com"))))
    assertNull(HostUrl.route("*.lab.example.com", emptyList()))
  }

  @Test
  fun aLoadBalancerIsHttpUnlessItsPortIs443() {
    assertEquals("http://192.168.0.241:8096", HostUrl.loadBalancer("192.168.0.241", 8096))
    assertEquals("http://192.168.0.241", HostUrl.loadBalancer("192.168.0.241", 80))
    assertEquals("https://192.168.0.241", HostUrl.loadBalancer("192.168.0.241", 443))
    assertEquals("http://lb.example.com:8443", HostUrl.loadBalancer("lb.example.com", 8443))
    assertEquals("http://lb.example.com", HostUrl.loadBalancer("lb.example.com", null))
  }
}
