package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonObject

/** What the name an ExternalName Service gives leads to: the Service of this cluster it stands for, null for any other, and why nothing answers by it. */
data class NamedOutside(val service: Ref? = null, val problem: Txt? = null, val health: PageHealth? = null)

/** Reads the name of an ExternalName Service: often another Service of the cluster, from a namespace to the next. */
object ExternalNames {
  /** The name of a Service inside a cluster, with the domain of the cluster or none after it. */
  private val INSIDE = Regex("""([a-z0-9-]+)\.([a-z0-9-]+)\.svc(?:\.(.+))?""")

  private val ADDRESS = Regex("""[0-9]{1,3}(\.[0-9]{1,3}){3}""")

  /** The domain a cluster has unless it was given another: under any other one, a name may be that of another cluster. */
  private const val USUAL_DOMAIN = "cluster.local"

  suspend fun read(client: KubeClient, service: JsonObject): NamedOutside {
    val name = service.text("spec", "externalName")?.trimEnd('.') ?: return NamedOutside()
    // The cluster's DNS makes an alias of the name, and an alias to an address does not exist: it answers nothing.
    // A proxy that reads the Service itself may still go to the address.
    if (ADDRESS.matches(name)) return NamedOutside(problem = txt(R.string.service_name_is_address), health = PageHealth.WARN)
    val (to, namespace, domain) = INSIDE.matchEntire(name)?.destructured ?: return NamedOutside()
    val ref = Ref("Service", namespace, to)
    val failure = runCatching { client.raw(KubeClient.collection("/api/v1", "services", namespace) + "/" + to) }.exceptionOrNull()
    return when {
      (failure as? KubeApiException)?.code != 404 -> NamedOutside(ref)
      domain.isEmpty() || domain == USUAL_DOMAIN -> NamedOutside(problem = txt(R.string.service_name_missing, to, namespace), health = PageHealth.FAIL)
      else -> NamedOutside()
    }
  }
}
