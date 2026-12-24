package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Test

class VolumeSizesTest {
  @Test
  fun largerSizesAreInTheUnitOfTheOneHeld() {
    assertEquals(listOf("15Gi", "20Gi", "30Gi", "50Gi"), VolumeSizes.larger("10Gi"))
    assertEquals(listOf("1.5Ti", "2Ti", "3Ti", "5Ti"), VolumeSizes.larger("1Ti"))
    assertEquals("a half is rounded up", "23Gi", VolumeSizes.larger("15Gi").first())
    assertEquals(emptyList<String>(), VolumeSizes.larger("much"))
  }
}
