package casa.nerds.lookout.integrations

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a container used in the last 7 days, for the form that sets what it asks for. */
class WeekUseTest {
  private val start = Instant.parse("2026-12-18T06:00:00Z")

  private fun points(vararg values: Double) = values.mapIndexed { i, v -> Point(start.plus(Duration.ofHours(i.toLong())), v) }

  /** Whether [pod] is one of the workload, as the store reads the pattern in its string. */
  private fun owns(kind: String, name: String, pod: String) = Regex(WeekUse.podsOf(kind, name)!!.replace("\\\\", "\\")).matches(pod)

  @Test
  fun thePodsOfEveryRolloutAreFoundAndNoOthers() {
    assertTrue(owns("Deployment", "web", "web-5d9c7b8f64-x2x9z"))
    assertTrue("a rollout before", owns("Deployment", "web", "web-7f8b6-kq4wz"))
    assertFalse("a workload named after it", owns("Deployment", "web", "web-worker-5d9c7b8f64-x2x9z"))
    assertFalse(owns("DaemonSet", "web", "web-agent"))
    assertTrue(owns("DaemonSet", "node.agent", "node.agent-x2x9z"))
    assertFalse(owns("DaemonSet", "node.agent", "node-agent-x2x9z"))
    assertTrue(owns("StatefulSet", "db", "db-10"))
    assertFalse(owns("StatefulSet", "db", "db-1-0"))
    assertTrue(owns("Pod", "shell", "shell"))
    assertNull(WeekUse.podsOf("CronJob", "backup"))
  }

  @Test
  fun aLongNameCutsTheHashOfItsPods() {
    val name = "a".repeat(50)
    assertTrue(owns("Deployment", name, "$name-5d9c7b8" + "x2x9z"))
    assertTrue(owns("Deployment", name, "$name-5d9c7-x2x9z"))
  }

  @Test
  fun theStoreIsAskedForOneContainer() {
    assertEquals("""max(max_over_time(rate(container_cpu_usage_seconds_total{namespace="shop",pod=~"db-[0-9]+",container="app"}[5m])[1h:5m]))""", WeekUse.queries("cpu", "shop", "db-[0-9]+", "app")!!.most)
    assertEquals("""avg(avg_over_time(container_memory_working_set_bytes{namespace="shop",pod=~"db-[0-9]+",container="app"}[1h]))""", WeekUse.queries("memory", "shop", "db-[0-9]+", "app")!!.average)
    assertNull(WeekUse.queries("nvidia.com/gpu", "shop", "db-[0-9]+", "app"))
  }

  @Test
  fun aWeekIsToldForAsLongAsTheStoreHasIt() {
    assertEquals(WeekUse(2.0, 9.0, Duration.ofHours(3)), WeekUse.of(points(1.0, 2.0, 3.0), points(4.0, 9.0, 5.0)))
    val hourly = DoubleArray(WeekUse.HOURS + 1) { 1.0 }
    assertEquals(Duration.ofDays(7), WeekUse.of(points(*hourly), points(*hourly))!!.over)
    assertNull(WeekUse.of(emptyList(), emptyList()))
  }
}
