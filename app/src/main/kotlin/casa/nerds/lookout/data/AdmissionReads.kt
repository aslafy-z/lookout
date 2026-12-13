package casa.nerds.lookout.data

import casa.nerds.lookout.kube.Admission
import casa.nerds.lookout.kube.AdmissionKind
import casa.nerds.lookout.kube.AdmissionRead
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.admissionBackends
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * The read behind [AdmissionRead]: the webhook configurations, the admission policies and their
 * bindings at the versions Lookout knows, the EndpointSlices of the Services the webhooks call
 * (one list per namespace, narrowed to those Services), and the labels of the namespaces when a
 * check picks namespaces by label. It runs inside a [ClusterData] call.
 */
object AdmissionReads {

  /** The plural of each kind read here. */
  private val PLURALS =
    mapOf(
      "MutatingWebhookConfiguration" to "mutatingwebhookconfigurations",
      "ValidatingWebhookConfiguration" to "validatingwebhookconfigurations",
      "ValidatingAdmissionPolicy" to "validatingadmissionpolicies",
      "ValidatingAdmissionPolicyBinding" to "validatingadmissionpolicybindings",
      "MutatingAdmissionPolicy" to "mutatingadmissionpolicies",
      "MutatingAdmissionPolicyBinding" to "mutatingadmissionpolicybindings",
    )

  suspend fun read(kube: KubeClient, versionOf: VersionOf): AdmissionRead = coroutineScope {
    val lists = PLURALS.keys.associateWith { kind -> async { list(kube, versionOf, kind) } }.mapValues { it.value.await() }
    // A kind the credentials may not list is told as unread; one the cluster does not serve is none.
    val unread = lists.filterValues { it == null }.keys.toList()
    fun of(kind: String) = lists[kind].orEmpty()
    val checks =
      (of("MutatingWebhookConfiguration") + of("ValidatingWebhookConfiguration")).flatMap(Admission::webhooks) +
        Admission.policies(AdmissionKind.MUTATING_POLICY, of("MutatingAdmissionPolicy"), of("MutatingAdmissionPolicyBinding")) +
        Admission.policies(AdmissionKind.VALIDATING_POLICY, of("ValidatingAdmissionPolicy"), of("ValidatingAdmissionPolicyBinding"))
    val services = checks.mapNotNull { it.service }
    val slices =
      async {
        runCatching {
            services.groupBy { it.namespace }.map { (ns, of) ->
              val names = of.map { it.name }.distinct().joinToString(",")
              async { items(kube.raw("/apis/discovery.k8s.io/v1/namespaces/$ns/endpointslices?labelSelector=" + java.net.URLEncoder.encode("kubernetes.io/service-name in ($names)", "UTF-8"))) }
            }.awaitAll().flatten()
          }
          .getOrNull()
      }
    val needsNamespaces = checks.any { c -> c.scopes.any { s -> (s.namespaceSelector as? JsonObject)?.isNotEmpty() == true } }
    val namespaces = async { if (needsNamespaces) MonitoringReads.namespaceLabels(kube) else emptyMap() }
    AdmissionRead(checks, slices.await()?.let { admissionBackends(services, it) }, namespaces.await(), unread)
  }

  /** Every object of [kind] at the version [versionOf] gives; empty when it is not served, null when the credentials may not list it. */
  private suspend fun list(kube: KubeClient, versionOf: VersionOf, kind: String): List<JsonObject>? {
    val version = versionOf(Admission.GROUP, kind) ?: return emptyList()
    return try {
      items(kube.raw("/apis/${Admission.GROUP}/$version/${PLURALS.getValue(kind)}")).map { o -> if (o["kind"] == null) JsonObject(o + ("kind" to kotlinx.serialization.json.JsonPrimitive(kind))) else o }
    } catch (e: KubeApiException) {
      when (e.code) {
        404 -> emptyList()
        403 -> null
        else -> throw e
      }
    }
  }

  private fun items(list: JsonObject): List<JsonObject> = (list["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
}
