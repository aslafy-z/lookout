package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerAddressTest {
  @Test
  fun aPersonMayLeaveTheSchemeOut() {
    assertEquals("https://192.168.1.20:6443", ServerAddress.typed(" 192.168.1.20:6443/ "))
    assertEquals("https://[fd00::1]:6443", ServerAddress.typed("[fd00::1]:6443"))
    assertEquals("http://localhost:8001", ServerAddress.typed("http://localhost:8001"))
    listOf("", "https://", "the lab", "http://192.168.1.20:8080", "ftp://192.168.1.20").forEach { assertNull(it, ServerAddress.typed(it)) }
  }

  @Test
  fun knowsTheAddressesOfTheDeviceItself() {
    listOf("https://127.0.0.1:6443", "https://127.0.1.1", "https://localhost:6550", "https://0.0.0.0:6443", "https://[::1]:6443", "https://kubernetes.docker.internal:6443", "https://k3d.localhost").forEach { assertTrue(it, ServerAddress.here(it)) }
    listOf("https://10.0.0.1:6443", "https://127.example.com", "https://localhost.example.com", "the lab").forEach { assertFalse(it, ServerAddress.here(it)) }
  }
}
