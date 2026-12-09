package casa.nerds.lookout.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MetricsSettledTest {
  @Test
  fun aStoreFoundSettlesAtOnce() {
    assertTrue(metricsSettled(MetricsSource.STORE, found = false, catalogRead = false))
  }

  @Test
  fun metricsServerOrNoneWaitsForTheIntegrationsAndTheCatalog() {
    for (live in listOf(MetricsSource.SERVER, MetricsSource.NONE)) {
      assertFalse("integrations not found yet: a store may come", metricsSettled(live, found = false, catalogRead = true))
      assertFalse("catalog not read: metrics-server unknown", metricsSettled(live, found = true, catalogRead = false))
      assertTrue(metricsSettled(live, found = true, catalogRead = true))
    }
  }
}
