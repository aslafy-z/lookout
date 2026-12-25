package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class NodePortsTest {
  private fun service(type: String, more: String = "", status: String = "{}") =
    Json.parseToJsonElement(
      """{"spec":{"type":"$type",$more"ports":[{"port":80,"nodePort":30080},{"port":443,"nodePort":30443,"protocol":"TCP"},{"port":53,"nodePort":30053,"protocol":"UDP"},{"port":9000}]},"status":$status}"""
    ).jsonObject

  private fun node(name: String, address: String?, ready: String = "True") =
    KubeNode(NodeMeta(name), status = NodeStatus(addresses = listOfNotNull(address?.let { NodeAddress("InternalIP", it) }), conditions = listOf(NodeCondition("Ready", ready))))

  private fun pod(node: String, ready: String = "True") =
    KubePod(PodMeta(name = "web-$node", namespace = "shop"), PodSpec(nodeName = node), PodStatus(phase = "Running", conditions = listOf(PodCondition("Ready", ready))))

  private val nodes = listOf(node("a", "192.168.0.11"), node("b", "192.168.0.12"), node("c", "192.168.0.13"))

  private fun shown(service: JsonObject, pods: List<KubePod>, on: List<KubeNode> = nodes) = NodePorts.urls(service, pods, on).map { (text, url) -> text.en() to url }

  @Test
  fun eachTcpPortIsReachedThroughAMachineThatRunsAPod() {
    val on = { ip: String -> listOf("$ip:30080" to "http://$ip:30080", "$ip:30443" to "https://$ip:30443") }
    assertEquals(on("192.168.0.12"), shown(service("NodePort"), listOf(pod("b"))))
    assertEquals("any machine passes it on", on("192.168.0.11"), shown(service("NodePort"), listOf(pod("b", ready = "False"))))
    assertEquals("one that is down does not answer", on("192.168.0.12"), shown(service("NodePort"), emptyList(), listOf(node("a", "192.168.0.11", ready = "Unknown"), node("b", "192.168.0.12"))))
  }

  @Test
  fun aServiceThatKeepsItsTrafficOnTheMachineNeedsOneWithAPod() {
    val local = service("NodePort", """"externalTrafficPolicy":"Local",""")
    assertEquals(listOf("192.168.0.13:30080", "192.168.0.13:30443"), shown(local, listOf(pod("c"))).map { it.first })
    assertEquals(emptyList<Pair<String, String>>(), shown(local, listOf(pod("c", ready = "False"))))
  }

  @Test
  fun aLoadBalancerIsReachedThatWayOnlyWithoutItsAddress() {
    assertEquals(listOf("192.168.0.11:30080", "192.168.0.11:30443"), shown(service("LoadBalancer"), emptyList()).map { it.first })
    assertEquals(emptyList<Pair<String, String>>(), shown(service("LoadBalancer", status = """{"loadBalancer":{"ingress":[{"ip":"192.168.0.241"}]}}"""), emptyList()))
    assertEquals(emptyList<Pair<String, String>>(), shown(service("ClusterIP"), emptyList()))
  }

  @Test
  fun theFactsOfTheServiceSayIt() {
    val service = service("NodePort")
    val machines = NodePorts.urls(service, emptyList(), nodes)
    assertEquals(listOf("192.168.0.11:30080", "192.168.0.11:30443"), ObjectFacts.service(service, machines = machines.keys).filter { it.first.en() == "Through a machine" }.map { it.second.en() })
  }

  @Test
  fun aPortOfAnotherProtocolHasItsAddressAndNothingToOpen() {
    fun url(port: String) = shown(Json.parseToJsonElement("""{"spec":{"type":"NodePort","ports":[{$port,"nodePort":30001}]}}""").jsonObject, emptyList()).single()
    assertEquals("192.168.0.11:30001" to null, url(""""port":5432"""))
    assertEquals("192.168.0.11:30001" to null, url(""""port":7000,"name":"redis""""))
    assertEquals("192.168.0.11:30001" to null, url(""""port":9090,"name":"grpc""""))
    assertEquals("192.168.0.11:30001" to "https://192.168.0.11:30001", url(""""port":8443"""))
    assertEquals("192.168.0.11:30001" to "http://192.168.0.11:30001", url(""""port":8123,"name":"main""""))
    assertEquals("192.168.0.11:30001" to "http://192.168.0.11:30001", url(""""port":8096"""))
    assertEquals("192.168.0.11:30001" to "http://192.168.0.11:30001", url(""""port":7000,"appProtocol":"kubernetes.io/ws","name":"web""""))
  }

  @Test
  fun anAddressOfIpv6IsWrittenInBrackets() {
    assertEquals("[2001:db8::11]:30080" to "http://[2001:db8::11]:30080", shown(service("NodePort"), emptyList(), listOf(node("a", "2001:db8::11"))).first())
  }
}
