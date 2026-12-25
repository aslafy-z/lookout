package casa.nerds.lookout.cloud.aws

import casa.nerds.lookout.R
import casa.nerds.lookout.text.TxtIOException
import casa.nerds.lookout.text.txt

/** The hosts of AWS's services. China and the European sovereign cloud have domains of their own. */
internal object AwsHosts {
  private val REGION = Regex("[a-z0-9]+(-[a-z0-9]+)+")

  /** Whether [name] can name a region: letters, digits and hyphens. */
  fun isRegion(name: String): Boolean = REGION.matches(name)

  /**
   * The address of [service] in [region], which a kubeconfig, a profile or the keyboard gave;
   * what is no region is refused.
   */
  fun url(service: String, region: String): String {
    if (!isRegion(region)) throw TxtIOException(txt(R.string.cloud_aws_not_a_region, region))
    val domain =
      when {
        region.startsWith("cn-") -> "amazonaws.com.cn"
        region.startsWith("eusc-") -> "amazonaws.eu"
        else -> "amazonaws.com"
      }
    return "https://$service.$region.$domain"
  }
}
