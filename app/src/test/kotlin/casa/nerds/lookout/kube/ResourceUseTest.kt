package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.Point
import casa.nerds.lookout.integrations.Series
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResourceUseTest {

  private val spec =
    """{"containers":[
    {"name":"whisper","resources":{"requests":{"cpu":"900m","memory":"1920Mi"},"limits":{"cpu":"1800m","memory":"3840Mi","nvidia.com/gpu":"1"}}},
    {"name":"proxy","resources":{"requests":{"cpu":"100m","memory":"128Mi"},"limits":{"cpu":"200m","memory":"256Mi"}}}]}"""

  private fun pod(name: String, spec: String = this.spec, phase: String = "Running") =
    KubeClient.json.decodeFromString(KubePod.serializer(), """{"metadata":{"name":"$name","namespace":"media"},"spec":$spec,"status":{"phase":"$phase"}}""")

  private fun asks(spec: String = this.spec) = ResourceUse.asks(KubeClient.json.parseToJsonElement("""{"spec":{"template":{"spec":$spec}}}""").jsonObject, "Deployment")!!

  private fun use(vararg of: Triple<String, Double, Double>) = PodsUse(of.associate { (pod, cpu, gib) -> pod to mapOf("whisper" to NodeUsage(cpu, gib * GI), "proxy" to NodeUsage(0.02, 0.0625 * GI)) })

  private fun words(line: ResourceLine) = line.words(0.85)?.en()

  @Test
  fun aPodAgainstWhatItAsksForAndMayUse() {
    val (cpu, memory, gpu) = ResourceUse.lines(asks(), listOf(pod("a")), use(Triple("a", 0.4, 3.4)))
    assertEquals("420m / 2", cpu.short.en())
    assertEquals(0.21f, cpu.fill!!, 0.001f)
    assertEquals(0.5f, cpu.mark!!, 0.001f)
    assertEquals("of the 1 asked for · limit 2", words(cpu))
    assertEquals("3.5Gi / 4Gi", memory.short.en())
    assertEquals("over the 2Gi asked for · 86 % of the limit, 4Gi", words(memory))
    assertEquals("nvidia.com/gpu", gpu.resource)
    assertEquals("1", gpu.short.en())
    assertNull("a device has no use to measure", gpu.fill)
    assertNull(words(gpu))
  }

  @Test
  fun thePodsOfAWorkloadAddUpAndSayWhatOneAsksFor() {
    val pods = listOf(pod("a"), pod("b"), pod("done", phase = "Succeeded"))
    val running = ResourceUse.running(pods)
    assertEquals(listOf("a", "b"), running.map { it.metadata.name })
    val (cpu, memory, gpu) = ResourceUse.lines(asks(), running, use(Triple("a", 0.4, 3.4), Triple("b", 0.2, 1.0)))
    assertEquals("640m / 4", cpu.short.en())
    assertEquals("of the 2 asked for · limit 4 · a pod: 1–2", words(cpu))
    assertEquals("4.5Gi / 8Gi", memory.short.en())
    assertEquals("2", gpu.short.en())
    assertEquals("a pod: 1", words(gpu))
    val shares = ResourceUse.pods(running, use(Triple("a", 0.2, 1.0), Triple("b", 0.4, 3.4)))
    assertEquals("the closest to a limit first", listOf("b", "a"), shares.map { it.pod })
    assertEquals("CPU 420m / 2 · memory 3.5Gi / 4Gi", ResourceUse.line(shares.first().lines).en())
  }

  @Test
  fun withoutTheUseTheLinesTellWhatIsAskedFor() {
    val (cpu, memory) = ResourceUse.lines(asks(), listOf(pod("a")), null)
    assertEquals("1–2", cpu.short.en())
    assertNull(cpu.fill)
    assertNull(words(cpu))
    assertEquals("2Gi–4Gi", memory.short.en())
    assertEquals("with no pod running, what one asks for", "1–2", ResourceUse.lines(asks(), emptyList(), null).first().short.en())
  }

  @Test
  fun withoutALimitTheBarEndsAtTheRequestOrAtTheUsePastIt() {
    val open = """{"containers":[{"name":"whisper","resources":{"requests":{"cpu":"1"}}}]}"""
    fun cpu(cores: Double) = ResourceUse.lines(asks(open), listOf(pod("a", open)), PodsUse(mapOf("a" to mapOf("whisper" to NodeUsage(cores, 1e6))))).first()
    assertEquals("400m, asks 1", cpu(0.4).short.en())
    assertEquals(0.4f, cpu(0.4).fill!!, 0.001f)
    assertNull(cpu(0.4).mark)
    assertEquals("of the 1 asked for · no limit", words(cpu(0.4)))
    assertEquals(1f, cpu(2.0).fill!!, 0.001f)
    assertEquals(0.5f, cpu(2.0).mark!!, 0.001f)
    assertEquals("over the 1 asked for · no limit", words(cpu(2.0)))
    assertNull(cpu(2.0).ofLimit)
  }

  @Test
  fun aLimitOnSomeContainersIsNoCeilingOfThePod() {
    val some = """{"containers":[{"name":"whisper","resources":{"limits":{"memory":"1Gi"},"requests":{"memory":"1Gi"}}},{"name":"proxy"}]}"""
    val memory = ResourceUse.lines(asks(some), listOf(pod("a", some)), use(Triple("a", 0.1, 0.5)))[1]
    assertNull(memory.limit)
    assertEquals("of the 1Gi asked for · no limit on 1 of 2 containers", words(memory))
  }

  @Test
  fun nothingSetAndNothingReadIsNoLine() {
    val bare = """{"containers":[{"name":"whisper"}]}"""
    assertTrue(ResourceUse.lines(asks(bare), listOf(pod("a", bare)), null).isEmpty())
    assertEquals("the use alone still shows", "400m", ResourceUse.lines(asks(bare), listOf(pod("a", bare)), PodsUse(mapOf("a" to mapOf("whisper" to NodeUsage(0.4, 1e6))))).first().short.en())
    assertEquals("No requests or limits", ResourceUse.line(ResourceUse.containers(asks(bare), null, null).single().second).en())
  }

  @Test
  fun eachContainerIsToldApart() {
    val (whisper, proxy) = ResourceUse.containers(asks(), "a", use(Triple("a", 0.4, 3.4)))
    assertEquals("whisper", whisper.first)
    assertEquals("CPU 400m / 1.8 · memory 3.4Gi / 3.75Gi · nvidia.com/gpu 1", ResourceUse.line(whisper.second).en())
    assertEquals("CPU 20m / 200m · memory 64Mi / 256Mi", ResourceUse.line(proxy.second).en())
  }

  @Test
  fun aCronJobAsksThroughItsJobs() {
    val job = """{"spec":{"jobTemplate":{"spec":{"template":{"spec":{"containers":[{"name":"backup","resources":{"requests":{"cpu":"250m"}}}]}}}}}}"""
    val asks = ResourceUse.asks(KubeClient.json.parseToJsonElement(job).jsonObject, "CronJob")!!
    assertEquals("250m, no limit", ResourceUse.lines(asks, emptyList(), null).first().short.en())
  }

  @Test
  fun theUseIsReadFromEitherSource() {
    val served = KubeClient.json.decodeFromString(PodMetricsList.serializer(), """{"items":[{"metadata":{"name":"a"},"containers":[{"name":"whisper","usage":{"cpu":"400m","memory":"1Gi"}}]}]}""")
    assertEquals(NodeUsage(0.4, GI), PodsUse.of(served.items).container("a", "whisper"))
    val at = Instant.EPOCH
    fun series(value: Double) = listOf(Series(mapOf("pod" to "a", "container" to "whisper"), listOf(Point(at, 9.0), Point(at, value), Point(at, Double.NaN))))
    assertEquals(PodsUse.of(served.items), PodsUse.of(series(0.4), series(GI)))
    assertNull(PodsUse.of(served.items).pod("b"))
  }

  @Test
  fun aUseIsWrittenShort() {
    fun cpu(v: Double) = ContainerResources.showUse("cpu", v)
    fun memory(v: Double) = ContainerResources.showUse("memory", v)
    assertEquals(listOf("0m", "<1m", "3m", "420m", "1.2", "12"), listOf(0.0, 0.0004, 0.0031, 0.4203, 1.234, 12.01).map(::cpu))
    assertEquals(listOf("0", "36Ki", "35.4Mi", "128Mi", "1.2Gi"), listOf(0.0, 36864.0, 37146624.0, 128 * 1048576.0, 1.17 * GI).map(::memory))
  }

  private companion object {
    const val GI = 1024.0 * 1024 * 1024
  }


  @Test
  fun podsNoSourceMeasuredAreTold() {
    val pods = listOf(pod("a"), pod("b"), pod("c"))
    val cpu = ResourceUse.lines(asks(), pods, use(Triple("a", 0.4, 3.4), Triple("b", 0.2, 1.0))).first()
    assertEquals("of the 3 asked for · limit 6 · measured on 2 of 3 pods · a pod: 1–2", words(cpu))
  }

  @Test
  fun theTotalAskedForCountsTheInitStepAsOnePodDoes() {
    val init = """{"initContainers":[{"name":"migrate","resources":{"requests":{"cpu":"2"}}}],"containers":[{"name":"app","resources":{"requests":{"cpu":"100m"}}}]}"""
    val pods = listOf(pod("a", init), pod("b", init))
    val cpu = ResourceUse.lines(asks(init), pods, PodsUse(pods.associate { it.metadata.name to mapOf("app" to NodeUsage(0.05, 1e6)) })).first()
    assertEquals("of the 4 asked for · no limit · a pod: 2, no limit", words(cpu))
  }
}
