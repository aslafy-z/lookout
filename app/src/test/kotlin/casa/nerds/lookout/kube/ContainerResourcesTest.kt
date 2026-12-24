package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContainerResourcesTest {

  private fun json(s: String): JsonElement = Json.parseToJsonElement(s)

  private fun told(asks: Map<String, Ask>) = ResourceUse.line(ResourceUse.containers(PodAsks(PodAsk(asks, false), listOf("" to asks)), null, null).single().second).en()

  private fun line(container: String) = told(ContainerResources.of(json(container)))

  @Test
  fun quantitiesReadEverySuffix() {
    assertEquals(0.1, ContainerResources.quantity("100m")!!, 1e-12)
    assertEquals(2.0, ContainerResources.quantity("2")!!, 1e-12)
    assertEquals(0.5, ContainerResources.quantity("0.5")!!, 1e-12)
    assertEquals(0.0005, ContainerResources.quantity("500u")!!, 1e-12)
    assertEquals(128.0 * 1024 * 1024, ContainerResources.quantity("128Mi")!!, 1e-3)
    assertEquals(1.5 * 1024 * 1024 * 1024, ContainerResources.quantity("1.5Gi")!!, 1e-3)
    assertEquals(64.0 * 1024, ContainerResources.quantity("64Ki")!!, 1e-3)
    assertEquals(128e6, ContainerResources.quantity("128M")!!, 1e-3)
    assertEquals(1e9, ContainerResources.quantity("1G")!!, 1e-3)
    assertEquals(2e3, ContainerResources.quantity("2k")!!, 1e-3)
    assertEquals(1e3, ContainerResources.quantity("1e3")!!, 1e-3)
    assertEquals(134217728.0, ContainerResources.quantity("134217728")!!, 1e-3)
    assertNull(ContainerResources.quantity("lots"))
  }

  @Test
  fun cpuShowsInMillicoresBelowACoreAndInCoresAbove() {
    assertEquals("100m", ContainerResources.show("cpu", 0.1))
    assertEquals("250m", ContainerResources.show("cpu", 0.25))
    assertEquals("1", ContainerResources.show("cpu", 1.0))
    assertEquals("1.5", ContainerResources.show("cpu", 1.5))
    assertEquals("1250m", ContainerResources.show("cpu", 1.25))
    assertEquals("12", ContainerResources.show("cpu", 12.0))
    assertEquals("0.5m", ContainerResources.show("cpu", 0.0005))
    assertEquals("0", ContainerResources.show("cpu", 0.0))
  }

  @Test
  fun bytesKeepTheUnitTheyReadCleanlyIn() {
    fun b(q: String) = ContainerResources.show("memory", ContainerResources.quantity(q)!!)
    assertEquals("128Mi", b("128Mi"))
    assertEquals("1.5Gi", b("1.5Gi"))
    assertEquals("1Gi", b("1024Mi"))
    assertEquals("1500Mi", b("1500Mi"))
    assertEquals("128M", b("128M"))
    assertEquals("2G", b("2G"))
    assertEquals("64Ki", b("64Ki"))
    assertEquals("123Mi", b("128974848"))
    assertEquals("512", b("512"))
    assertEquals("15900Mi", b("15900Mi"))
    // What a machine has is a round number of Ki alone, too long to read.
    assertEquals("62.7Gi", b("65780432Ki"))
    assertEquals("931Gi", b("975714008Ki"))
    // A sum that is clean in no unit: the largest binary unit, rounded.
    assertEquals("1.2Gi", ContainerResources.show("memory", 1.17 * 1024 * 1024 * 1024 + 12345))
    assertEquals("1Gi", ContainerResources.show("ephemeral-storage", 1024.0 * 1024 * 1024))
    assertEquals("2Mi", ContainerResources.show("hugepages-2Mi", 2.0 * 1024 * 1024))
  }

  @Test
  fun countsShowAsNumbers() {
    assertEquals("1", ContainerResources.show("nvidia.com/gpu", 1.0))
    assertEquals("4", ContainerResources.show("nvidia.com/gpu", 4.0))
  }

  @Test
  fun aContainerRowSaysRequestToLimit() {
    assertEquals(
      "CPU 100m–500m · memory 128Mi–256Mi",
      line("""{"resources":{"requests":{"cpu":"100m","memory":"128Mi"},"limits":{"cpu":"500m","memory":"256Mi"}}}"""),
    )
  }

  @Test
  fun anEqualRequestAndLimitShowOnce() {
    assertEquals("CPU 500m · memory 1Gi", line("""{"resources":{"requests":{"cpu":"0.5","memory":"1Gi"},"limits":{"cpu":"500m","memory":"1024Mi"}}}"""))
  }

  @Test
  fun aLimitAloneIsAlsoTheRequestAsKubernetesDefaultsIt() {
    assertEquals("CPU 1 · memory 256Mi", line("""{"resources":{"limits":{"cpu":"1","memory":"256Mi"}}}"""))
  }

  @Test
  fun whatIsMissingIsSaid() {
    assertEquals("CPU 100m, no limit · memory not set", line("""{"resources":{"requests":{"cpu":"100m"}}}"""))
    assertEquals("CPU not set · memory 64Mi–128Mi", line("""{"resources":{"requests":{"memory":"64Mi"},"limits":{"memory":"128Mi"}}}"""))
  }

  @Test
  fun nothingSetIsOneQuietLine() {
    assertEquals("No requests or limits", line("""{"name":"app"}"""))
    assertEquals("No requests or limits", line("""{"resources":{}}"""))
  }

  @Test
  fun ephemeralStorageAndExtendedResourcesShowWhenSet() {
    assertEquals(
      "CPU 2 · memory 8Gi · ephemeral storage 1Gi–2Gi · nvidia.com/gpu 1",
      line(
        """{"resources":{"requests":{"cpu":"2","memory":"8Gi","ephemeral-storage":"1Gi","nvidia.com/gpu":"1"},
        "limits":{"cpu":"2","memory":"8Gi","ephemeral-storage":"2Gi","nvidia.com/gpu":"1"}}}"""
      ),
    )
  }

  @Test
  fun aPodAddsItsContainersAndSidecars() {
    val pod =
      ContainerResources.pod(
        json(
          """{"initContainers":[{"name":"proxy","restartPolicy":"Always","resources":{"requests":{"cpu":"50m","memory":"32Mi"},"limits":{"cpu":"100m","memory":"64Mi"}}}],
          "containers":[{"name":"web","resources":{"requests":{"cpu":"100m","memory":"128Mi"},"limits":{"cpu":"500m","memory":"256Mi"}}},
          {"name":"cache","resources":{"requests":{"cpu":"150m","memory":"96Mi"},"limits":{"cpu":"400m","memory":"192Mi"}}}]}"""
        )
      )
    assertEquals("CPU 300m–1 · memory 256Mi–512Mi", told(pod.asks))
    assertFalse(pod.initCounted)
  }

  @Test
  fun aPodCountsItsLargestInitContainerNotTheirSum() {
    val pod =
      ContainerResources.pod(
        json(
          """{"initContainers":[{"name":"migrate","resources":{"requests":{"cpu":"1","memory":"64Mi"},"limits":{"cpu":"2","memory":"64Mi"}}},
          {"name":"seed","resources":{"requests":{"cpu":"500m","memory":"32Mi"},"limits":{"cpu":"1","memory":"32Mi"}}}],
          "containers":[{"name":"web","resources":{"requests":{"cpu":"200m","memory":"256Mi"},"limits":{"cpu":"500m","memory":"512Mi"}}}]}"""
        )
      )
    // CPU: the migration's 1 core is more than the app's 200m; memory: the app's 256Mi is more than any init container.
    assertEquals("CPU 1–2 · memory 256Mi–512Mi", told(pod.asks))
    assertTrue(pod.initCounted)
  }

  @Test
  fun anInitContainerRunsBesideTheSidecarsStartedBeforeIt() {
    val pod =
      ContainerResources.pod(
        json(
          """{"initContainers":[{"name":"proxy","restartPolicy":"Always","resources":{"requests":{"cpu":"300m"}}},
          {"name":"migrate","resources":{"requests":{"cpu":"500m"}}}],
          "containers":[{"name":"web","resources":{"requests":{"cpu":"100m"}}}]}"""
        )
      )
    // The app phase asks for 400m (web + proxy); the migration runs beside the proxy: 800m.
    assertEquals(0.8, pod.asks.getValue("cpu").request!!, 1e-9)
  }

  @Test
  fun oneContainerWithoutALimitLeavesThePodWithoutOne() {
    val pod =
      ContainerResources.pod(
        json(
          """{"initContainers":[{"name":"migrate","resources":{"requests":{"memory":"16Mi"}}}],
          "containers":[{"name":"web","resources":{"requests":{"memory":"128Mi"},"limits":{"memory":"256Mi"}}}]}"""
        )
      )
    assertEquals("CPU not set · memory 128Mi, no limit", told(pod.asks))
  }

  @Test
  fun podLevelResourcesWinOverTheContainers() {
    val pod =
      ContainerResources.pod(
        json(
          """{"resources":{"requests":{"cpu":"1"},"limits":{"cpu":"2"}},
          "containers":[{"name":"web","resources":{"requests":{"cpu":"100m"}}}]}"""
        )
      )
    assertEquals(Ask(1.0, 2.0), pod.asks.getValue("cpu"))
  }

  @Test
  fun allReplicasMultiplyThePod() {
    val pod = ContainerResources.pod(json("""{"containers":[{"name":"web","resources":{"requests":{"cpu":"100m","memory":"128Mi"},"limits":{"memory":"256Mi"}}}]}"""))
    assertEquals("CPU 300m, no limit · memory 384Mi–768Mi", told(pod.times(3).asks))
  }

  @Test
  fun aGpuNamedByOneContainerIsBoundedForThePod() {
    // A container that does not name an extended resource gets none of it: the pod's GPU limit is the one container's.
    val pod =
      ContainerResources.pod(
        json(
          """{"initContainers":[{"name":"log","restartPolicy":"Always","resources":{"requests":{"cpu":"10m","memory":"16Mi"},"limits":{"cpu":"50m","memory":"32Mi"}}}],
          "containers":[{"name":"infer","resources":{"requests":{"cpu":"1","memory":"1Gi","nvidia.com/gpu":"1"},"limits":{"cpu":"2","memory":"2Gi","nvidia.com/gpu":"1"}}}]}"""
        )
      )
    assertEquals("1", told(pod.asks).substringAfter("nvidia.com/gpu ").substringBefore(" "))
    assertFalse(told(pod.asks).contains("nvidia.com/gpu 1, no limit"))
  }

  @Test
  fun lessThanAByteIsShownAsWrittenWrong() {
    // `100m` of memory is a tenth of a byte: a chart mistake that "0" would hide.
    assertEquals("<1", ContainerResources.show("memory", ContainerResources.quantity("100m")!!))
  }

  @Test
  fun theInitNoteShowsOnlyWhenAnInitContainerSetsTheTotal() {
    val pod =
      ContainerResources.pod(
        json(
          """{"initContainers":[{"name":"wait","resources":{"requests":{"cpu":"10m","memory":"8Mi"}}}],
          "containers":[{"name":"web","resources":{"requests":{"cpu":"200m","memory":"256Mi"}}}]}"""
        )
      )
    assertFalse(pod.initCounted)
  }

  @Test
  fun aPodLevelLimitIsTheRequestOnlyWhereNoContainerAsks() {
    val asking = ContainerResources.pod(json("""{"resources":{"limits":{"memory":"4Gi"}},"containers":[{"name":"web","resources":{"requests":{"memory":"192Mi"}}},{"name":"log","resources":{"requests":{"memory":"64Mi"}}}]}"""))
    assertEquals(Ask(256.0 * 1024 * 1024, 4.0 * 1024 * 1024 * 1024), asking.asks.getValue("memory"))
    val silent = ContainerResources.pod(json("""{"resources":{"limits":{"memory":"4Gi"}},"containers":[{"name":"web"}]}"""))
    assertEquals(Ask(4.0 * 1024 * 1024 * 1024, 4.0 * 1024 * 1024 * 1024), silent.asks.getValue("memory"))
  }


  @Test
  fun theOverheadOfTheRuntimeAddsToTheRequestAndToALimitThatIsSet() {
    val pod = ContainerResources.pod(json("""{"overhead":{"cpu":"250m","memory":"160Mi"},"containers":[{"name":"a","resources":{"requests":{"cpu":"1"},"limits":{"cpu":"2"}}}]}""")).asks
    assertEquals(Ask(1.25, 2.25), pod["cpu"])
    assertEquals(Ask(160.0 * 1024 * 1024, null), pod["memory"])
  }
}
