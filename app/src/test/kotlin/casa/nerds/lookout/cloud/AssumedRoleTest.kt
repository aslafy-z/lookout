package casa.nerds.lookout.cloud

import casa.nerds.lookout.cloud.aws.AwsConfig
import casa.nerds.lookout.cloud.aws.AwsSso
import casa.nerds.lookout.cloud.aws.AwsWay
import casa.nerds.lookout.cloud.aws.EksToken
import casa.nerds.lookout.cloud.aws.Sts
import casa.nerds.lookout.kube.Auth
import casa.nerds.lookout.kube.Kubeconfig
import casa.nerds.lookout.testing.FakeServer
import java.util.Base64
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The role a kubeconfig asks `aws eks get-token` or aws-iam-authenticator to assume, from the
 * file to the token: read from the plugin, carried by what the sign-in sheet keeps, and assumed
 * through STS before the token is signed.
 */
class AssumedRoleTest {
  private val server = FakeServer()

  private val base
    get() = server.url("").toString().trimEnd('/')

  private fun clients() = CloudClients(server.client, sts = Sts(server.client) { base }, stsEndpoint = { base }, sso = AwsSso(server.client, { base }, { base }))

  private val now = 1_796_637_600L

  private fun url(token: String) = Base64.getUrlDecoder().decode(token.removePrefix(EksToken.PREFIX)).decodeToString()

  private fun plugin(args: String, command: String = "aws"): CloudPlugin.Eks {
    val text =
      """
      apiVersion: v1
      kind: Config
      clusters:
      - name: demo
        cluster: {server: "https://ABCDEF.gr7.us-west-2.eks.amazonaws.com"}
      users:
      - name: arn:aws:eks:us-west-2:111122223333:cluster/demo
        user:
          exec:
            apiVersion: client.authentication.k8s.io/v1beta1
            command: $command
            args: [$args]
      contexts:
      - name: demo
        context: {cluster: demo, user: "arn:aws:eks:us-west-2:111122223333:cluster/demo"}
      """
        .trimIndent()
    return (Kubeconfig.parse(text).resolve("demo").auth as Auth.Cloud).plugin as CloudPlugin.Eks
  }

  private fun assumed(id: String) =
    "<AssumeRoleResponse><AssumeRoleResult><Credentials><AccessKeyId>$id</AccessKeyId><SecretAccessKey>s</SecretAccessKey><SessionToken>role-session</SessionToken>" +
      "<Expiration>${java.time.Instant.ofEpochSecond(now + 3600)}</Expiration></Credentials></AssumeRoleResult></AssumeRoleResponse>"

  @Test
  fun aKubeconfigWithRoleArnMintsWithThatRole() {
    val eks = plugin("eks, get-token, --cluster-name, demo, --region, us-west-2, --role-arn, arn:aws:iam::111122223333:role/eks-viewer")
    assertEquals("arn:aws:iam::111122223333:role/eks-viewer", eks.roleArn)
    // The sheet's role field opens on the kubeconfig's role: the keys it keeps assume it.
    val keys = CloudCredentials.AwsKeys("AKIDEXAMPLE", "secret", roleArn = eks.roleArn, region = eks.region!!)
    server.enqueue(MockResponse(body = assumed("ASIAVIEWER")))
    val token = CloudMinter(eks, clients()).mint(keys, now).token.token
    val assume = server.takeRequest()
    assertTrue(assume.body!!.utf8().contains("RoleArn=arn%3Aaws%3Aiam%3A%3A111122223333%3Arole%2Feks-viewer"))
    assertTrue(assume.headers["Authorization"]!!.contains("Credential=AKIDEXAMPLE/"))
    // The token is signed by the role, not by the key.
    assertTrue(url(token).contains("X-Amz-Credential=ASIAVIEWER%2F"))
    assertTrue(url(token).contains("x-k8s-aws-id"))
  }

  @Test
  fun awsIamAuthenticatorsRoleFlagIsTheSame() {
    assertEquals("arn:aws:iam::111122223333:role/eks-viewer", plugin("token, -i, demo, -r, arn:aws:iam::111122223333:role/eks-viewer", command = "aws-iam-authenticator").roleArn)
  }

  @Test
  fun anSsoProfilePlusARoleMintsWithThatRole() {
    val eks = plugin("eks, get-token, --cluster-name, demo, --region, us-west-2, --profile, dev, --role-arn, arn:aws:iam::210987654321:role/eks-admin")
    assertEquals("dev", eks.profile)
    // The profile of the laptop, imported from ~/.aws: IAM Identity Center, then the kubeconfig's role on top.
    val config = AwsConfig.parse(javaClass.getResource("/aws/config")!!.readText()).config
    val way = config.way(eks.profile!!, eks.region, eks.roleArn) as AwsWay.Sso
    assertEquals("arn:aws:iam::210987654321:role/eks-admin", way.roleArn)
    // What the sheet keeps once the device code is approved.
    val sso = CloudCredentials.AwsSso(way.startUrl, way.ssoRegion, way.accountId, way.roleName, way.region!!, "cid", "csecret", now + 86400, "at1", now + 3600, "rt1", roleArn = way.roleArn)
    server.enqueue(MockResponse(body = """{"roleCredentials":{"accessKeyId":"ASIASSO","secretAccessKey":"s","sessionToken":"st","expiration":${(now + 3600) * 1000}}}"""))
    server.enqueue(MockResponse(body = assumed("ASIAADMIN")))
    val token = CloudMinter(eks, clients()).mint(sso, now).token.token
    assertEquals("at1", server.takeRequest().headers["x-amz-sso_bearer_token"])
    val assume = server.takeRequest()
    assertTrue(assume.body!!.utf8().contains("RoleArn=arn%3Aaws%3Aiam%3A%3A210987654321%3Arole%2Feks-admin"))
    // The permission set's keys assume the role; the role signs the token.
    assertTrue(assume.headers["Authorization"]!!.contains("Credential=ASIASSO/"))
    assertTrue(url(token).contains("X-Amz-Credential=ASIAADMIN%2F"))
  }
}
