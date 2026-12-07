package casa.nerds.lookout.talos

import casa.nerds.lookout.kube.CertificateEnd
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TalosCertificateTest {

  // Self-signed, made for this test with `openssl req -x509 -subj /O=...`, valid through 2026.
  private val admin =
    """
    -----BEGIN CERTIFICATE-----
    MIIBGTCBzKADAgECAhQkrkfvgwhZVUoFVrHKkpnlfQqOtTAFBgMrZXAwEzERMA8G
    A1UECgwIb3M6YWRtaW4wHhcNMjYwMTAxMDAwMDAwWhcNMjcwMTAxMDAwMDAwWjAT
    MREwDwYDVQQKDAhvczphZG1pbjAqMAUGAytlcAMhAPnKtQtIi1TBea8goN84fuwo
    1gTWu9f8z/3ooZr5ISBrozIwMDAdBgNVHQ4EFgQUF1yk2Q9Zr9Rexg799EzHQc4V
    yVcwDwYDVR0TAQH/BAUwAwEB/zAFBgMrZXADQQDIZOH8y9NmzkgHWpKl8KuWLPMw
    YZI25q7KNrmOPjYiKsveTCHbUVCqGtr2BOEJ/iWeyp4qII7EVYkrRW9IVegI
    -----END CERTIFICATE-----
    """
      .trimIndent()

  private val readerAndBackup =
    """
    -----BEGIN CERTIFICATE-----
    MIIBTjCCAQCgAwIBAgIUYnSoqCEqiZr/ZoTD2bJJXOVp6akwBQYDK2VwMC0xEjAQ
    BgNVBAoMCW9zOnJlYWRlcjEXMBUGA1UECgwOb3M6ZXRjZDpiYWNrdXAwHhcNMjYw
    MTAxMDAwMDAwWhcNMjcwMTAxMDAwMDAwWjAtMRIwEAYDVQQKDAlvczpyZWFkZXIx
    FzAVBgNVBAoMDm9zOmV0Y2Q6YmFja3VwMCowBQYDK2VwAyEA+cq1C0iLVMF5ryCg
    3zh+7CjWBNa71/zP/eihmvkhIGujMjAwMB0GA1UdDgQWBBQXXKTZD1mv1F7GDv30
    TMdBzhXJVzAPBgNVHRMBAf8EBTADAQH/MAUGAytlcANBALlNO3Jl3wRX41YMsHn5
    E/nahFASE6U5WhrUJrWLqPxdR0ldFJILupoF2ojdvVOPdA9H9rV+AnAeOaZbtqJc
    2wk=
    -----END CERTIFICATE-----
    """
      .trimIndent()

  private val end = Instant.parse("2027-01-01T00:00:00Z").epochSecond
  private val day = 24 * 3600L

  @Test
  fun readsTheRoleAndTheEndOfACertificate() {
    val certificate = TalosCertificate.read(admin)!!
    assertEquals(listOf("os:admin"), certificate.roles)
    assertEquals(end, certificate.expires)
  }

  @Test
  fun readsEveryRole() {
    assertEquals(listOf("os:reader", "os:etcd:backup"), TalosCertificate.read(readerAndBackup)!!.roles)
  }

  @Test
  fun whatIsNotACertificateReadsAsNone() {
    assertNull(TalosCertificate.read("CRT"))
    assertNull(TalosCertificate.read(""))
  }

  @Test
  fun aCertificateIsFlaggedInItsLastThirtyDaysAndOnceOver() {
    val certificate = TalosCertificate.read(admin)!!
    assertEquals(CertificateEnd.Left.Fine, certificate.left(end - 31 * day))
    assertEquals(CertificateEnd.Left.Soon(30), certificate.left(end - 30 * day))
    assertEquals(CertificateEnd.Left.Soon(1), certificate.left(end - day))
    assertEquals(CertificateEnd.Left.Soon(0), certificate.left(end - 3600))
    assertEquals(CertificateEnd.Left.Over, certificate.left(end))
    assertEquals(CertificateEnd.Left.Over, certificate.left(end + day))
  }
}
