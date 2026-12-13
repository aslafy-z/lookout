package casa.nerds.lookout.demo

import casa.nerds.lookout.talos.CosiEvent
import casa.nerds.lookout.talos.Definitions
import casa.nerds.lookout.talos.GrpcException
import casa.nerds.lookout.talos.TalosClient
import casa.nerds.lookout.talos.TalosEvents
import casa.nerds.lookout.talos.TalosOp
import casa.nerds.lookout.talos.FileContent
import casa.nerds.lookout.talos.TalosPath
import com.google.protobuf.ByteString
import com.google.protobuf.Timestamp
import cosi.resource.ResourceOuterClass
import dev.talos.api.common.Common
import dev.talos.api.machine.Machine
import java.net.InetSocketAddress
import java.net.Proxy
import java.time.Duration
import java.time.Instant
import java.util.Base64
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The demo's machines answer the real [TalosClient] from recorded messages, and never leave the phone. */
class DemoTalosTest {

  private val captured = Instant.parse("2026-12-07T10:00:00Z")
  private var now = captured
  private val network = mutableListOf<String>()
  private val base =
    OkHttpClient.Builder()
      .eventListener(
        object : EventListener() {
          override fun dnsStart(call: Call, domainName: String) {
            network += "dns $domainName"
          }

          override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
            network += "connect $inetSocketAddress"
          }
        }
      )
      .build()

  private val talos = TalosClient(DemoHttp.talos(base) { DemoTalos.parse(DATA) { now } })

  @Test
  fun readsAMachineByItsAddressOrItsName() = runBlocking {
    val info = talos.node("10.7.0.21")
    assertEquals("v1.14.6", info.version)
    assertEquals(listOf("kubelet"), info.services.map { it.id })
    assertEquals("v1.14.6", talos.node("worker-1").version)
    // No node header: the endpoint's machine.
    assertEquals("worker-1", talos.node(null).hostname)
    assertTrue(network.isEmpty())
  }

  @Test
  fun listsGetsAndWatchesResourcesWithTheirTimesMoved() = runBlocking {
    now = captured.plus(Duration.ofHours(5))
    val listed = talos.list("runtime", "MachineStatuses.runtime.talos.dev", "10.7.0.21")
    assertEquals(listOf("machine"), listed.map { it.id })
    assertEquals(Instant.parse("2026-12-07T14:55:00Z"), listed.single().updated)
    assertEquals("machine", talos.get("runtime", "MachineStatuses.runtime.talos.dev", "machine", "10.7.0.21")?.id)
    assertNull(talos.get("runtime", "MachineStatuses.runtime.talos.dev", "other", "10.7.0.21"))
    val watched = withTimeout(5_000) { talos.watch("runtime", "MachineStatuses.runtime.talos.dev", null, "10.7.0.21").take(2).toList() }
    assertTrue(watched[0] is CosiEvent.Put && watched[1] == CosiEvent.Bootstrapped)
    // What exists, then nothing: a quiet machine, not an ended watch.
    assertNull(withTimeoutOrNull(600) { talos.watch("runtime", "MachineStatuses.runtime.talos.dev", null, "10.7.0.21").take(3).toList() })
    assertTrue(withTimeout(5_000) { talos.watch("runtime", "MachineStatuses.runtime.talos.dev", "gone", "10.7.0.21").first() } is CosiEvent.Gone)
  }

  @Test
  fun servesNoTypeThatHoldsSecretsEvenOneItHeld() = runBlocking {
    assertEquals(2, talos.list("meta", "ResourceDefinitions.meta.cosi.dev", null).size)
    for (call in listOf<suspend () -> Any?>(
      { talos.list("secrets", OS_ROOT, "10.7.0.21") },
      { talos.get("secrets", OS_ROOT, "os", "10.7.0.21") },
      { withTimeout(5_000) { talos.watch("secrets", OS_ROOT, null, "10.7.0.21").first() } },
    )) {
      val e = runCatching { call() }.exceptionOrNull()
      assertTrue("$e", e is GrpcException && e.code == 9)
    }
  }

  @Test
  fun opensDirectoriesAndFilesItHolds() = runBlocking {
    val etc = talos.open("10.7.0.21", "/etc") as TalosPath.Directory
    assertEquals(listOf("hosts"), etc.entries.map { it.name })
    assertEquals("127.0.0.1 localhost\n", ((talos.open("10.7.0.21", "/etc/hosts") as TalosPath.File).content as FileContent.Text).text)
    assertEquals(5, (runCatching { talos.open("10.7.0.21", "/opt") }.exceptionOrNull() as GrpcException).code)
  }

  @Test
  fun servesLogsAndEventsAndAnEmptyKernelLog() = runBlocking {
    now = captured.plus(Duration.ofDays(2))
    assertEquals(listOf("kubelet started", "kubelet ready"), withTimeout(5_000) { talos.followServiceLogs("10.7.0.21", "kubelet", tail = 10).take(2).toList() })
    val event = withTimeout(5_000) { talos.events("10.7.0.21", 10).first() }
    assertEquals(EVENT_AT.plus(Duration.ofDays(2)), event.at)
    assertNull(withTimeoutOrNull(600) { talos.followDmesg("10.7.0.21").first() })
  }

  @Test
  fun refusesEveryChangeToAMachine() = runBlocking {
    for (op in listOf(TalosOp.Reboot("10.7.0.21"), TalosOp.ServiceRestart("10.7.0.21", "kubelet"))) {
      val refused = runCatching { talos.send(op) }.exceptionOrNull() as GrpcException
      assertEquals(7, refused.code)
    }
    assertTrue(network.isEmpty())
  }

  @Test
  fun anEtcdSnapshotSaysTheDemoHoldsNoDatabase() = runBlocking {
    val refused = runCatching { talos.etcdSnapshot("10.7.0.11").toList() }.exceptionOrNull() as GrpcException
    assertEquals(9, refused.code)
    assertTrue(network.isEmpty())
  }

  @Test
  fun anXidKeepsAllButItsSecondsWhenMoved() {
    val id = "d4ma8s0r5hpcohnobe1g"
    val moved = Xid.shifted(id, 3_600)
    assertEquals(TalosEvents.time(id)!!.plusSeconds(3_600), TalosEvents.time(moved))
    assertEquals(id.substring(7), moved.substring(7))
    assertEquals(id, Xid.shifted(moved, -3_600))
  }

  private companion object {
    val EVENT_AT: Instant = TalosEvents.time("d4ma8s0r5hpcohnobe1g")!!

    const val OS_ROOT = "OSRootSecrets.secrets.talos.dev"

    fun b64(bytes: ByteArray): String = "\"" + Base64.getEncoder().encodeToString(bytes) + "\""

    val DATA: String = run {
      val version = Machine.VersionResponse.newBuilder().addMessages(Machine.Version.newBuilder().setVersion(Machine.VersionInfo.newBuilder().setTag("v1.14.6").setArch("amd64"))).build()
      val hostname = Machine.HostnameResponse.newBuilder().addMessages(Machine.Hostname.newBuilder().setHostname("worker-1")).build()
      val services = Machine.ServiceListResponse.newBuilder().addMessages(Machine.ServiceList.newBuilder().addServices(Machine.ServiceInfo.newBuilder().setId("kubelet").setState("Running").setHealth(Machine.ServiceHealth.newBuilder().setHealthy(true)))).build()
      val status =
        ResourceOuterClass.Resource.newBuilder()
          .setMetadata(ResourceOuterClass.Metadata.newBuilder().setNamespace("runtime").setType("MachineStatuses.runtime.talos.dev").setId("machine").setUpdated(Timestamp.newBuilder().setSeconds(Instant.parse("2026-12-07T09:55:00Z").epochSecond)))
          .setSpec(ResourceOuterClass.Spec.newBuilder().setYamlSpec("stage: running\nstatus:\n  ready: true\n"))
          .build()
      fun definition(id: String, spec: String) = b64(ResourceOuterClass.Resource.newBuilder().setMetadata(ResourceOuterClass.Metadata.newBuilder().setNamespace("meta").setType("ResourceDefinitions.meta.cosi.dev").setId(id)).setSpec(ResourceOuterClass.Spec.newBuilder().setYamlSpec(spec)).build().toByteArray())
      val osRoot = ResourceOuterClass.Resource.newBuilder().setMetadata(ResourceOuterClass.Metadata.newBuilder().setNamespace("secrets").setType(OS_ROOT).setId("os")).setSpec(ResourceOuterClass.Spec.newBuilder().setYamlSpec("issuingCA: not-a-real-key\n")).build()
      fun info(name: String, dir: Boolean, relative: String = name.substringAfterLast('/')) = b64(Machine.FileInfo.newBuilder().setName(name).setRelativeName(relative).setIsDir(dir).setMode(if (dir) (1 shl 31) or 0x1ed else 0x1a4).build().toByteArray())
      fun data(text: String) = b64(Common.Data.newBuilder().setBytes(ByteString.copyFromUtf8(text)).build().toByteArray())
      val event = Machine.Event.newBuilder().setId("d4ma8s0r5hpcohnobe1g").setData(com.google.protobuf.Any.newBuilder().setTypeUrl("talos/runtime/machine.ServiceStateEvent").setValue(Machine.ServiceStateEvent.newBuilder().setService("kubelet").setAction(Machine.ServiceStateEvent.Action.RUNNING).build().toByteString())).build()
      """
      {"capturedAt": "2026-12-07T10:00:00Z", "endpoint": "10.7.0.21",
      "definitions": [${definition("machinestatuses", Definitions.machineStatuses)}, ${definition("osrootsecrets", Definitions.osRoot)}],
      "nodes": {"10.7.0.21": {
        "hostname": "worker-1",
        "unary": {
          "machine.MachineService/Version": {"message": ${b64(version.toByteArray())}},
          "machine.MachineService/Hostname": {"message": ${b64(hostname.toByteArray())}},
          "machine.MachineService/ServiceList": {"message": ${b64(services.toByteArray())}},
          "machine.MachineService/EtcdStatus": {"status": 12, "message": "etcd is not running on a worker"}
        },
        "cosi": {"runtime|MachineStatuses.runtime.talos.dev": [${b64(status.toByteArray())}], "secrets|$OS_ROOT": [${b64(osRoot.toByteArray())}]},
        "files": {
          "/etc": {"list": [${info("/etc", true, ".")}, ${info("/etc/hosts", false)}]},
          "/etc/hosts": {"list": [${info("/etc/hosts", false)}], "read": [${data("127.0.0.1 localhost\n")}]}
        },
        "logs": {"kubelet": [${data("kubelet started\n")}, ${data("kubelet ready\n")}]},
        "events": [${b64(event.toByteArray())}]
      }}}
      """
    }
  }
}
