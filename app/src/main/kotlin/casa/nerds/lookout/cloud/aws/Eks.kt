// Ported in part from kubenav (https://github.com/kubenav/kubenav), cmd/kubenav/aws.go, AWSGetToken.
// MIT License, Copyright (c) 2026 Rico Berger: see THIRD_PARTY_NOTICES at the root of this repository.
package casa.nerds.lookout.cloud.aws

import java.net.URI
import java.time.Instant
import java.util.Base64

/**
 * The bearer token of an EKS cluster, made as `aws eks get-token` and `aws-iam-authenticator
 * token` make it: a presigned STS GetCallerIdentity URL that names the cluster in the signed
 * header `x-k8s-aws-id`. The API server sends that URL to STS, which says who signed it.
 */
object EksToken {
  const val PREFIX = "k8s-aws-v1."
  const val CLUSTER_HEADER = "x-k8s-aws-id"

  /** EKS takes a token for 15 minutes after the time it was signed at, whatever its X-Amz-Expires says. */
  const val LIFETIME_SECONDS = 15 * 60L

  /** What the AWS tools sign the URL for; EKS goes by [LIFETIME_SECONDS] instead. */
  private const val PRESIGN_SECONDS = 60L

  /** The regional STS endpoint of [region], the one both AWS tools use. */
  fun stsEndpoint(region: String): String = "https://sts.$region.${if (region.startsWith("cn-")) "amazonaws.com.cn" else "amazonaws.com"}"

  /** The presigned GetCallerIdentity URL for [clusterId] (the cluster's name, or its id for a local cluster on Outposts). */
  fun url(credentials: AwsCredentials, clusterId: String, region: String, at: Instant, endpoint: String = stsEndpoint(region)): String {
    val base = URI(endpoint)
    val host = base.host + (if (base.port == -1) "" else ":${base.port}")
    val request = AwsRequest("GET", host, "/", listOf("Action" to "GetCallerIdentity", "Version" to "2011-06-15"), mapOf(CLUSTER_HEADER to clusterId))
    val query = SigV4(credentials, region, "sts").presign(request, at, PRESIGN_SECONDS)
    return "${base.scheme}://$host/?" + query.joinToString("&") { (k, v) -> SigV4.encode(k) + "=" + SigV4.encode(v) }
  }

  fun token(credentials: AwsCredentials, clusterId: String, region: String, at: Instant, endpoint: String = stsEndpoint(region)): String =
    PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(url(credentials, clusterId, region, at, endpoint).toByteArray())
}
