package casa.nerds.lookout.cloud

import casa.nerds.lookout.kube.Auth
import casa.nerds.lookout.kube.ExecPluginException
import casa.nerds.lookout.kube.Kubeconfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The kubeconfigs the clouds' own tools write (`src/test/resources/kubeconfig/cloud/`), and the plugin Lookout reads in each. */
class CloudExecTest {
  private fun auth(fixture: String): Auth {
    val config = Kubeconfig.parse(javaClass.getResource("/kubeconfig/cloud/$fixture.yaml")!!.readText())
    return config.resolve(config.currentContext!!).auth
  }

  private fun plugin(fixture: String) = (auth(fixture) as Auth.Cloud).plugin

  @Test
  fun readsTheAwsCliKubeconfig() {
    assertEquals(
      CloudPlugin.Eks("my-cluster", "us-west-2", roleArn = "arn:aws:iam::111122223333:role/eks-viewer", profile = "dev", accountId = "111122223333"),
      plugin("eks-aws-cli"),
    )
  }

  @Test
  fun readsEksctlWithEitherTool() {
    // No --region with aws-iam-authenticator: the endpoint's host tells it.
    assertEquals(CloudPlugin.Eks("staging", "eu-west-1", roleArn = "arn:aws:iam::444455556666:role/admin"), plugin("eks-eksctl-authenticator"))
    assertEquals(CloudPlugin.Eks("dev", "ap-southeast-2"), plugin("eks-eksctl-aws"))
  }

  @Test
  fun readsGkeFromThePluginAndTheOldAuthProvider() {
    assertEquals(CloudPlugin.Gke("my-project", "us-central1-c", "my-cluster"), plugin("gke"))
    assertEquals(CloudPlugin.Gke("legacy-project", "europe-west1", "old"), plugin("gke-auth-provider"))
  }

  @Test
  fun readsAzureKubeloginInEachLoginMode() {
    assertEquals(
      CloudPlugin.Aks("6dae42f8-4368-4678-94ff-3960e28e3630", "80faf920-1908-4b52-b5ef-a8e7bedfc67a", "00000000-1111-2222-3333-444444444444", AzureCloud.PUBLIC, "devicecode"),
      plugin("aks-devicecode"),
    )
    assertEquals(CloudPlugin.Aks("6dae42f8-4368-4678-94ff-3960e28e3630", null, null, AzureCloud.CHINA, "azurecli"), plugin("aks-azurecli"))
    val spn = plugin("aks-spn") as CloudPlugin.Aks
    assertTrue(spn.servicePrincipal)
    assertEquals("9a8b7c6d-5e4f-3a2b-1c0d-ef9876543210", spn.clientId)
  }

  @Test
  fun readsDoctl() {
    assertEquals(CloudPlugin.DigitalOcean("bd5f5959-5e1e-4205-a714-a914373942af"), plugin("doks"))
  }

  @Test
  fun readsBothRancherCommands() {
    assertEquals(CloudPlugin.Rancher("rancher.example.com", "downstream", "c-m-abcd1234"), plugin("rancher-token"))
    val external = plugin("rancher-auth-get-token") as CloudPlugin.Rancher
    assertEquals("https://rancher.example.com", external.base)
    assertEquals("u-x7k2p", external.user)
  }

  @Test
  fun leavesTokensAndKubeloginOidcAsTheyWere() {
    assertTrue(auth("rancher-embedded-token") is Auth.Token)
    assertTrue(auth("oidc-kubelogin") is Auth.Oidc)
  }

  @Test
  fun stillRefusesPluginsItDoesNotKnow() {
    assertNull(CloudExec.parse("/usr/local/bin/vault-k8s-login", listOf("token"), emptyMap(), "u", "https://k"))
    assertNull(CloudExec.parse("aws", listOf("sts", "get-caller-identity"), emptyMap(), "u", "https://k"))
    // kubelogin of int128 without OIDC flags is not Azure's.
    assertNull(CloudExec.parse("kubelogin", listOf("get-token", "--oidc-issuer-url=https://id.example.com"), emptyMap(), "u", "https://k"))
    val config =
      Kubeconfig.parse(
        """
        clusters: [{name: c, cluster: {server: "https://k"}}]
        users: [{name: u, user: {exec: {command: teleport-login, args: [kube, credentials]}}}]
        contexts: [{name: x, context: {cluster: c, user: u}}]
        """.trimIndent()
      )
    assertThrows(ExecPluginException::class.java) { config.resolve("x") }
  }

  @Test
  fun takesTheRegionFromTheEnvironmentOrTheArn() {
    assertEquals("eu-central-1", (CloudExec.parse("aws", listOf("eks", "get-token", "--cluster-name", "c"), mapOf("AWS_REGION" to "eu-central-1"), "u", "https://k") as CloudPlugin.Eks).region)
    assertEquals("us-east-2", (CloudExec.parse("aws", listOf("eks", "get-token", "--cluster-name", "c"), emptyMap(), "arn:aws:eks:us-east-2:123456789012:cluster/c", "https://k") as CloudPlugin.Eks).region)
    assertNull((CloudExec.parse("aws", listOf("eks", "get-token", "--cluster-name", "c"), emptyMap(), "u", "https://k") as CloudPlugin.Eks).region)
    // A local cluster on Outposts is named by its id in the token.
    assertEquals("0123-abcd", (CloudExec.parse("aws", listOf("eks", "get-token", "--cluster-name", "c", "--cluster-id", "0123-abcd"), emptyMap(), "u", "https://k") as CloudPlugin.Eks).clusterId)
  }
}
