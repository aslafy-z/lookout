package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class PodNetworkTest {
  private fun rows(spec: String) = PodNetwork.rows(Json.parseToJsonElement("{$spec}")).map { (label, value) -> label.en() to value.en() }

  @Test
  fun aPodOfItsOwnNetworkSaysNothing() {
    assertEquals(emptyList<Pair<String, String>>(), PodNetwork.rows(null))
    assertEquals(emptyList<Pair<String, String>>(), rows(""))
    assertEquals(emptyList<Pair<String, String>>(), rows(""""dnsPolicy":"ClusterFirst","hostNetwork":false,"dnsConfig":{},"hostAliases":[]"""))
  }

  @Test
  fun aPodSaysItsAddresses() {
    fun address(pod: String) = PodNetwork.address(Json.parseToJsonElement(pod))?.let { (label, value) -> label.en() to value.en() }
    assertEquals("Address" to "10.244.0.7", address("""{"status":{"podIP":"10.244.0.7"}}"""))
    assertEquals("Address" to "10.244.0.7, fd00::7", address("""{"status":{"podIP":"10.244.0.7","podIPs":[{"ip":"10.244.0.7"},{"ip":"fd00::7"}]}}"""))
    assertEquals("another pod may have it", null, address("""{"status":{"phase":"Succeeded","podIP":"10.244.0.7"}}"""))
    assertEquals("not given one yet", null, address("""{"status":{"phase":"Pending"}}"""))
    assertEquals("it has that of its machine", null, address("""{"spec":{"hostNetwork":true},"status":{"podIP":"192.0.2.5","podIPs":[{"ip":"192.0.2.5"}]}}"""))
  }

  @Test
  fun aPodOnTheNetworkOfItsMachineAsksTheDnsOfTheMachine() {
    val shared = "Shares with its machine" to "network"
    val machine = "DNS" to "the machine's, not the cluster's"
    assertEquals(listOf(shared, machine), rows(""""hostNetwork":true"""))
    assertEquals(listOf(shared, machine), rows(""""hostNetwork":true,"dnsPolicy":"ClusterFirst""""))
    assertEquals(listOf(shared), rows(""""hostNetwork":true,"dnsPolicy":"ClusterFirstWithHostNet""""))
    assertEquals(listOf(machine), rows(""""dnsPolicy":"Default""""))
    assertEquals(listOf("Shares with its machine" to "network, processes, IPC"), rows(""""hostNetwork":true,"hostPID":true,"hostIPC":true,"dnsPolicy":"ClusterFirstWithHostNet""""))
  }

  @Test
  fun containersThatSeeEachOthersProcessesAreTold() {
    assertEquals(listOf("Its containers share" to "processes"), rows(""""shareProcessNamespace":true"""))
    assertEquals(emptyList<Pair<String, String>>(), rows(""""shareProcessNamespace":false"""))
  }

  @Test
  fun whatAPodAddsToItsDnsAndItsHostsFileIsWrittenAsInTheFile() {
    val config = """"dnsConfig":{"nameservers":["192.0.2.53","192.0.2.54"],"searches":["lab.example"],"options":[{"name":"ndots","value":"2"},{"name":"edns0"}]}"""
    val added = "192.0.2.53 192.0.2.54 · search lab.example · options ndots:2 edns0"
    assertEquals(listOf("DNS" to added), rows(""""dnsPolicy":"None",$config"""))
    assertEquals(listOf("DNS" to "the machine's, not the cluster's · $added"), rows(""""dnsPolicy":"Default",$config"""))
    assertEquals(listOf("Hosts file" to "192.0.2.4 db.lab.example db, 192.0.2.5 cache"), rows(""""hostAliases":[{"ip":"192.0.2.4","hostnames":["db.lab.example","db"]},{"ip":"192.0.2.5","hostnames":["cache"]}]"""))
  }
}
