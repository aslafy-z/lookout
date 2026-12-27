package casa.nerds.lookout.demo

import casa.nerds.lookout.integrations.ArgoLists
import casa.nerds.lookout.integrations.ArgoModule
import casa.nerds.lookout.integrations.ArgoRolloutsModule
import casa.nerds.lookout.integrations.CertManagerLists
import casa.nerds.lookout.integrations.CertManagerModule
import casa.nerds.lookout.integrations.CertManagerPages
import casa.nerds.lookout.integrations.CrossplaneModule
import casa.nerds.lookout.integrations.GatewayApiModule
import casa.nerds.lookout.integrations.HelmModule
import casa.nerds.lookout.integrations.HelmReads
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.Integrations
import casa.nerds.lookout.integrations.ServiceRef
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.ClaimList
import casa.nerds.lookout.kube.CronRuns
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.PodState
import casa.nerds.lookout.kube.QuietNow
import casa.nerds.lookout.kube.VolumeStats
import casa.nerds.lookout.text.raw
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The demo of a quiet day (`demo_quiet`) holds nothing Now lists, and what a quiet Now tells. */
class DemoQuietTest {

  private val data = listOf("src/main/assets/demo/cluster.json", "app/src/main/assets/demo/cluster.json").map(::File).first { it.exists() }.inputStream().use(DemoData::read)
  private val now = data.capturedAt
  private val kube = KubeClient(DemoHttp.SERVER, DemoHttp.client(OkHttpClient()) { DemoApi(data, quiet = { true }, clock = { now }) })

  @Test
  fun noPodFailsOrWaitsAndNoWorkloadIsShort() = runBlocking {
    val states = kube.podSummaries().groupBy { it.state }
    assertEquals(emptyList<String>(), (states[PodState.FAIL].orEmpty() + states[PodState.PENDING].orEmpty()).map { it.name })
    assertTrue(states[PodState.OK].orEmpty().size >= 80)
    assertTrue(kube.replicaCounts("Deployment").none { it.short })
  }

  @Test
  fun noAlertFiresAndNoAppOrReleaseNeedsAPerson() = runBlocking {
    val am = Integration(IntegrationKind.ALERTMANAGER, raw(""), ServiceRef("monitoring", "alertmanager-operated", 9093))
    assertTrue(Integrations.alerts(kube, am).isEmpty())
    val apps = Integrations.argoApps(kube, "v1alpha1")
    assertTrue(apps.size >= 5 && ArgoModule.problems(ArgoLists(apps), now).isEmpty())
    val helm = HelmReads.releases(kube)
    val releases = helm.releases
    assertEquals(3, releases.size)
    assertTrue(HelmModule.problems(helm, now).isEmpty())
    assertEquals(3, HelmModule.revised(releases, now).size)
    assertTrue(ArgoModule.synced(apps, now).isNotEmpty())
  }

  @Test
  fun noRolloutWaitsForAPerson() = runBlocking {
    assertEquals(emptyList<JsonObject>(), ArgoRolloutsModule.read(kube) { _, _ -> "v1alpha1" })
  }

  @Test
  fun whatCrossplaneMakesIsReady() = runBlocking {
    val catalog = ApiCatalog(kube.discoverKinds())
    val read = CrossplaneModule.read(kube) { group, kind -> catalog.version(group, kind) }
    assertEquals(3, read.composites.single().second.size)
    assertTrue(CrossplaneModule.problems(read, now).isEmpty())
  }

  @Test
  fun everyRouteIsTakenAndResolved() = runBlocking {
    val catalog = ApiCatalog(kube.discoverKinds())
    val read = GatewayApiModule.read(kube) { group, kind -> catalog.version(group, kind) }
    assertEquals(10, read.routes.size)
    assertTrue(GatewayApiModule.problems(read, now).isEmpty())
  }

  @Test
  fun aCertificateAndAVolumeAreComingUp() = runBlocking {
    val certificates = (kube.raw("/apis/${CertManagerPages.GROUP}/v1/certificates")["items"] as JsonArray).map { it as JsonObject }
    assertTrue(CertManagerModule.problems(CertManagerLists(certificates), now).isEmpty())
    assertEquals(listOf("mqtt"), CertManagerModule.endsAhead(CertManagerLists(certificates), now).map { it.name })
    val claims = kube.get("/api/v1/persistentvolumeclaims", ClaimList.serializer()).items
    val use = VolumeStats.read(kube, kube.listNodes().items.map { it.metadata.name }, claims)
    assertTrue(Attention.volumes(use).isEmpty())
    assertTrue(Attention.disks(use, now).isEmpty())
    assertEquals(setOf(41), use.disks.values.map { it.main.percent.roundToInt() }.toSet())
    assertEquals(listOf("pg-main-1" to 78), QuietNow.volumes(use).map { it.name to it.percent })
    val cronJobs = (kube.raw("/apis/batch/v1/cronjobs")["items"] as JsonArray).map { it as JsonObject }
    assertEquals(listOf("recyclarr"), CronRuns.ahead(cronJobs, now).map { it.name })
  }
}
