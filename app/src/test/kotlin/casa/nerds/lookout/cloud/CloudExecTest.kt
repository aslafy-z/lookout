package casa.nerds.lookout.cloud

import casa.nerds.lookout.kube.Auth
import casa.nerds.lookout.kube.ExecPluginException
import casa.nerds.lookout.kube.Kubeconfig
import casa.nerds.lookout.kube.KubeconfigException
import casa.nerds.lookout.text.en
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

  /** Login mode, then whether Lookout signs in the same identity, the sheet's note, the person's client, the principal's client. */
  private data class Way(val mode: AzureLogin, val elsewhere: Boolean, val note: String?, val personClient: String?, val principalClient: String?)

  private val kubeloginClient = "80faf920-1908-4b52-b5ef-a8e7bedfc67a"
  private val principal = "9a8b7c6d-5e4f-3a2b-1c0d-ef9876543210"
  private val asPersonOrPrincipal = "Sign in as a person or a service principal the cluster lets in, or give this device its own identity."

  private val ways =
    mapOf(
      "aks-devicecode" to Way(AzureLogin.DEVICE_CODE, false, null, kubeloginClient, null),
      "aks-interactive" to Way(AzureLogin.INTERACTIVE, false, "On the computer, kubelogin signs you in through the browser. Lookout signs in the same account with a code.", kubeloginClient, null),
      "aks-ropc" to Way(AzureLogin.ROPC, false, "On the computer, kubelogin signs you in with your password. Lookout never asks for it: it signs in the same account with a code.", kubeloginClient, null),
      "aks-azurecli" to Way(AzureLogin.AZURE_CLI, false, "On the computer, kubelogin takes the token of your Azure CLI sign-in (az login). Lookout signs in the same account with a code.", null, null),
      "aks-spn" to Way(AzureLogin.SPN, false, null, null, principal),
      "aks-spn-certificate" to
        Way(AzureLogin.SPN, true, "This service principal signs in with a certificate, which Lookout cannot use. Add a client secret to it in Microsoft Entra ID, sign in as a person the cluster lets in, or give this device its own identity.", null, principal),
      "aks-msi" to Way(AzureLogin.MSI, true, "On the computer, kubelogin signs in as the managed identity of the Azure machine it runs on, which this device does not have. $asPersonOrPrincipal", null, null),
      "aks-workloadidentity" to
        Way(
          AzureLogin.WORKLOAD_IDENTITY,
          true,
          "On the computer, kubelogin signs in as the workload identity of the pod it runs in, which this device does not have. Sign in as a person, as its application with a client secret, or give this device its own identity.",
          null,
          "22222222-3333-4444-5555-666666666666",
        ),
    )

  @Test
  fun eachAzureLoginModeSaysWhatLookoutDoesInstead() {
    for ((fixture, way) in ways) {
      val aks = plugin(fixture) as CloudPlugin.Aks
      assertEquals(fixture, way, Way(aks.mode, aks.identityElsewhere, aks.note?.en(), aks.personClient, aks.principalClient))
    }
    // Workload identity names its tenant in the pod's environment.
    assertEquals("00000000-1111-2222-3333-444444444444", (plugin("aks-workloadidentity") as CloudPlugin.Aks).tenantId)
    assertTrue((plugin("aks-spn-certificate") as CloudPlugin.Aks).certificate)
  }

  @Test
  fun azureLoginModesWithoutAFixture() {
    fun aks(login: String, env: Map<String, String> = emptyMap()) = CloudExec.parse("kubelogin", listOf("get-token", "--server-id", "s", "-l", login), env, "u", "https://k") as CloudPlugin.Aks
    assertEquals(
      Way(AzureLogin.AZD, false, "On the computer, kubelogin takes the token of your Azure Developer CLI sign-in (azd auth login). Lookout signs in the same account with a code.", null, null),
      aks("azd").let { Way(it.mode, it.identityElsewhere, it.note?.en(), it.personClient, it.principalClient) },
    )
    assertEquals(
      "On the computer, kubelogin signs in as the service connection of an Azure Pipelines job, which this device does not have. $asPersonOrPrincipal",
      aks("azurepipelines").note?.en(),
    )
    val unknown = aks("newmode")
    assertEquals(AzureLogin.OTHER, unknown.mode)
    assertTrue(unknown.identityElsewhere)
    assertEquals("Lookout does not know kubelogin --login newmode. $asPersonOrPrincipal", unknown.note?.en())
    // A certificate given through the environment, as kubelogin reads it.
    assertTrue(aks("spn", mapOf("AAD_SERVICE_PRINCIPAL_CLIENT_CERTIFICATE" to "/sp.pem")).certificate)
    assertTrue(aks("spn", mapOf("AZURE_CLIENT_CERTIFICATE_PATH" to "/sp.pem")).certificate)
  }

  @Test
  fun azureKubeloginWithoutItsServerIdSaysHowToWriteItAgain() {
    val config = Kubeconfig.parse(javaClass.getResource("/kubeconfig/cloud/aks-no-server-id.yaml")!!.readText())
    val error = assertThrows(KubeconfigException::class.java) { config.resolve("lab-aks") }
    assertEquals(
      "Line 19: User \"clusterUser_lab_lab-aks\" runs Azure's kubelogin without --server-id, the application of the cluster to sign in for",
      error.what.en(),
    )
    assertEquals("Write it again with az aks get-credentials, then kubelogin convert-kubeconfig -l devicecode.", error.fix?.en())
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
    assertNull((CloudExec.parse("aws", listOf("--region", "example.com/", "eks", "get-token", "--cluster-name", "c"), emptyMap(), "u", "https://k") as CloudPlugin.Eks).region)
    // A switch of the AWS CLI takes no value, and a cluster on IPv6 has another domain.
    for ((server, region) in listOf("https://ab.gr7.us-west-2.api.aws" to "us-west-2", "https://ab.gr7.us-east-1.eks.global.api.aws" to "us-east-1", "https://ab.gr7.cn-north-1.eks.amazonaws.com.cn" to "cn-north-1")) {
      assertEquals(region, (CloudExec.parse("aws", listOf("--no-cli-pager", "eks", "get-token", "--cluster-name", "c"), emptyMap(), "u", server) as CloudPlugin.Eks).region)
    }
    // A local cluster on Outposts is named by its id in the token.
    assertEquals("0123-abcd", (CloudExec.parse("aws", listOf("eks", "get-token", "--cluster-name", "c", "--cluster-id", "0123-abcd"), emptyMap(), "u", "https://k") as CloudPlugin.Eks).clusterId)
  }
}
