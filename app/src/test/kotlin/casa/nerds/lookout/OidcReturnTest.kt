package casa.nerds.lookout

import casa.nerds.lookout.text.MainSources
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OidcReturnTest {
  @Test
  fun eachInstallGetsItsOwnSignInsBack() {
    assertEquals("casa.nerds.lookout:/oidc", LookoutApplication.oidcReturn("casa.nerds.lookout"))
    assertEquals("casa.nerds.lookout.dev:/oidc", LookoutApplication.oidcReturn("casa.nerds.lookout.dev"))
  }

  @Test
  fun theReturnActivityTakesTheSchemeOfTheAppId() {
    val manifest = File(MainSources.strings.parentFile.parentFile.parentFile, "AndroidManifest.xml").readText()
    val oidc = manifest.substringAfter("android:name=\".OidcReturnActivity\"").substringBefore("</activity>")
    assertTrue(oidc, oidc.contains("<data android:scheme=\"\${applicationId}\" />"))
  }
}
