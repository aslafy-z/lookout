package casa.nerds.lookout.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PrivateAddressTest {
  @Test
  fun theRangesOfPrivateNetworksAndOfTailscaleArePrivate() {
    for (a in listOf("10.0.0.1", "172.16.0.1", "172.31.255.1", "192.168.0.8", "100.64.0.1", "100.127.3.4", "fd00::1", "FC01:0:0:0:0:0:0:1")) assertEquals(a, true, PrivateAddress.isPrivate(a))
    for (a in listOf("192.0.2.1", "172.15.0.1", "172.32.0.1", "100.63.0.1", "100.128.0.1", "2001:db8::1", "k8s.lab.internal", "10.0.0", "10.a.0.1", "")) assertEquals(a, false, PrivateAddress.isPrivate(a))
  }

  @Test
  fun theAddressDialedIsJudgedNotThePhonesOwn() {
    assertEquals(true, PrivateAddress.dialed("failed to connect to /10.0.0.1 (port 6443) from /192.0.2.7 (port 41000) after 10000ms", null))
    assertEquals(false, PrivateAddress.dialed("failed to connect to /192.0.2.1 (port 6443) from /192.168.1.5 (port 41000) after 10000ms", null))
    assertEquals(true, PrivateAddress.dialed("Failed to connect to k8s.lab.internal/192.168.0.8:6443", "https://k8s.lab.internal:6443"))
    assertEquals(true, PrivateAddress.dialed("Failed to connect to /[fd00::1]:6443", null))
    assertEquals(false, PrivateAddress.dialed("Failed to connect to k8s.example.com/192.0.2.1:443", "https://10.0.0.1:6443"))
  }

  @Test
  fun aFailureThatNamesNoAddressIsJudgedByTheServer() {
    assertEquals(true, PrivateAddress.dialed("timeout", "https://10.0.0.1:6443"))
    assertEquals(true, PrivateAddress.dialed("timeout", "https://[fd00::1]:6443/k8s"))
    assertEquals(false, PrivateAddress.dialed("timeout", "https://k8s.example.com:6443"))
    assertEquals(false, PrivateAddress.dialed("timeout", null))
  }
}
