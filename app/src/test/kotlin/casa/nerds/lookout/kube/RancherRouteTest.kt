package casa.nerds.lookout.kube

import casa.nerds.lookout.cloud.CloudPlugin
import casa.nerds.lookout.intake.ConfigPreview
import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Kubeconfigs Rancher writes for a cluster with its authorized cluster endpoint on
 * (`src/test/resources/kubeconfig/cloud/rancher-ace*.yaml`): which context goes through Rancher
 * and which straight to the cluster, and how the import sheet words them.
 */
class RancherRouteTest {
  private fun fixture(name: String) = javaClass.getResource("/kubeconfig/cloud/$name.yaml")!!.readText()

  private fun routes(name: String): Map<String, RancherRoute?> = Kubeconfig.parse(fixture(name)).let { config -> config.contexts.associate { it.name to config.resolve(it.name).rancher } }

  @Test
  fun tokenContextsOfOneFileAreToldApart() {
    val through = RancherRoute.ThroughRancher("rancher.example.com", "c-m-abcd1234")
    val direct = RancherRoute.Direct("rancher.example.com", "c-m-abcd1234")
    assertEquals(mapOf("downstream" to through, "downstream-cp-1" to direct, "downstream-cp-2" to direct), routes("rancher-ace"))
  }

  @Test
  fun anExecContextOfTheEndpointSaysSoToItsSignIn() {
    assertEquals(
      mapOf("edge" to RancherRoute.ThroughRancher("rancher.example.com", "c-m-wxyz9876"), "edge-fqdn" to RancherRoute.Direct("rancher.example.com", "c-m-wxyz9876")),
      routes("rancher-ace-fqdn"),
    )
    val config = Kubeconfig.parse(fixture("rancher-ace-fqdn"))
    assertEquals(CloudPlugin.Rancher("rancher.example.com", "edge", "c-m-wxyz9876", direct = true), (config.resolve("edge-fqdn").auth as Auth.Cloud).plugin)
    assertEquals(CloudPlugin.Rancher("rancher.example.com", "edge", "c-m-wxyz9876"), (config.resolve("edge").auth as Auth.Cloud).plugin)
  }

  @Test
  fun otherKubeconfigsHaveNoRoute() {
    assertEquals(mapOf("downstream" to RancherRoute.ThroughRancher("rancher.example.com", "c-m-abcd1234")), routes("rancher-embedded-token"))
    assertNull(routes("aks-devicecode").values.single())
    assertNull(RancherRoute.proxied("https://10.0.0.1:6443"))
    // Rancher served under a path keeps its host.
    assertEquals(RancherRoute.ThroughRancher("ops.example.com:8443", "local"), RancherRoute.proxied("https://ops.example.com:8443/rancher/k8s/clusters/local/"))
  }

  @Test
  fun theImportSheetSaysWhichWayEachContextGoes() {
    val preview = ConfigPreview.of(fixture("rancher-ace")) as ConfigPreview.Kube
    assertEquals(
      listOf(
        "downstream" to "Through Rancher at rancher.example.com",
        "downstream-cp-1" to "Straight to the cluster, past Rancher (authorized cluster endpoint)",
        "downstream-cp-2" to "Straight to the cluster, past Rancher (authorized cluster endpoint)",
      ),
      preview.contexts.map { it.name to it.route?.en() },
    )
    assertEquals(
      "Through Rancher works wherever Rancher answers. Straight to the cluster still works when Rancher is down, but this device must reach the cluster's own address.",
      preview.routes?.en(),
    )
    // One way only: nothing to choose.
    assertNull((ConfigPreview.of(fixture("rancher-embedded-token")) as ConfigPreview.Kube).routes)
  }
}
