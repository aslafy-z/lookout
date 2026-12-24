package casa.nerds.lookout.demo

import casa.nerds.lookout.kube.Admission
import casa.nerds.lookout.kube.AdmissionOp
import casa.nerds.lookout.kube.AdmissionRead
import casa.nerds.lookout.kube.AdmissionState
import casa.nerds.lookout.kube.AdmissionTarget
import casa.nerds.lookout.kube.admissionBackends
import casa.nerds.lookout.kube.placed
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Admission webhooks and policies for the demo cluster, so its pages have an Admission tab: a
 * policy engine whose webhooks catch pods, workloads, Services, ConfigMaps and Secrets outside the
 * system namespaces, cert-manager's own webhooks, a volume guard on the workloads and claims of
 * `media` whose Service has no ready endpoint and that fails closed (a claim's tab says "1 down" in
 * red; its second webhook, on the pods of `media`, turns them away, which a workload's tab tells
 * under "On its pods": "2 down"),
 * an image mirror on the pods and workloads of `home` whose Service has no ready endpoint either
 * but that fails open (its tab says "1 down" in amber), and three policies (Argo CD apps, Nodes,
 * Deployments).
 */
object DemoAdmission {
  private val json = Json { ignoreUnknownKeys = true }

  private val SYSTEM = """{"matchExpressions": [{"key": "kubernetes.io/metadata.name", "operator": "NotIn", "values": ["kube-system", "kube-public", "kube-node-lease"]}]}"""

  private val MUTATING =
    """
    [{"apiVersion": "admissionregistration.k8s.io/v1", "kind": "MutatingWebhookConfiguration",
      "metadata": {"name": "policy-engine", "uid": "7d0c4f0e-5a43-4a8e-9a55-0d6c1f1b2a01", "creationTimestamp": "2026-12-07T16:29:40Z"},
      "webhooks": [{"name": "mutate.policy-engine.lookout.dev", "admissionReviewVersions": ["v1"],
        "clientConfig": {"service": {"name": "policy-engine", "namespace": "kube-system", "path": "/mutate", "port": 443}},
        "failurePolicy": "Ignore", "matchPolicy": "Equivalent", "sideEffects": "None", "timeoutSeconds": 10, "namespaceSelector": $SYSTEM,
        "rules": [{"apiGroups": [""], "apiVersions": ["v1"], "operations": ["CREATE", "UPDATE"], "resources": ["pods"]},
                  {"apiGroups": ["apps"], "apiVersions": ["v1"], "operations": ["CREATE", "UPDATE"], "resources": ["deployments", "statefulsets", "daemonsets"]}]}]},
     {"apiVersion": "admissionregistration.k8s.io/v1", "kind": "MutatingWebhookConfiguration",
      "metadata": {"name": "cert-manager-webhook", "uid": "7d0c4f0e-5a43-4a8e-9a55-0d6c1f1b2a02", "creationTimestamp": "2026-12-07T16:30:18Z"},
      "webhooks": [{"name": "webhook.cert-manager.io", "admissionReviewVersions": ["v1"],
        "clientConfig": {"service": {"name": "cert-manager-webhook", "namespace": "cert-manager", "path": "/mutate", "port": 443}},
        "failurePolicy": "Fail", "matchPolicy": "Equivalent", "sideEffects": "None", "timeoutSeconds": 30,
        "rules": [{"apiGroups": ["cert-manager.io"], "apiVersions": ["v1"], "operations": ["CREATE"], "resources": ["certificaterequests"]}]}]},
     {"apiVersion": "admissionregistration.k8s.io/v1", "kind": "MutatingWebhookConfiguration",
      "metadata": {"name": "image-mirror", "uid": "7d0c4f0e-5a43-4a8e-9a55-0d6c1f1b2a16", "creationTimestamp": "2026-12-10T09:41:27Z"},
      "webhooks": [{"name": "mutate.image-mirror.lookout.dev", "admissionReviewVersions": ["v1"],
        "clientConfig": {"service": {"name": "image-mirror", "namespace": "kube-system", "path": "/mutate", "port": 443}},
        "failurePolicy": "Ignore", "matchPolicy": "Equivalent", "sideEffects": "None", "timeoutSeconds": 3,
        "namespaceSelector": {"matchExpressions": [{"key": "kubernetes.io/metadata.name", "operator": "In", "values": ["home"]}]},
        "rules": [{"apiGroups": [""], "apiVersions": ["v1"], "operations": ["CREATE"], "resources": ["pods"]},
                  {"apiGroups": ["apps"], "apiVersions": ["v1"], "operations": ["CREATE", "UPDATE"], "resources": ["deployments", "statefulsets"]}]}]}]
    """

  private val VALIDATING =
    """
    [{"apiVersion": "admissionregistration.k8s.io/v1", "kind": "ValidatingWebhookConfiguration",
      "metadata": {"name": "policy-engine", "uid": "7d0c4f0e-5a43-4a8e-9a55-0d6c1f1b2a03", "creationTimestamp": "2026-12-07T16:29:40Z"},
      "webhooks": [{"name": "validate.policy-engine.lookout.dev", "admissionReviewVersions": ["v1"],
        "clientConfig": {"service": {"name": "policy-engine", "namespace": "kube-system", "path": "/validate", "port": 443}},
        "failurePolicy": "Fail", "matchPolicy": "Equivalent", "sideEffects": "None", "timeoutSeconds": 10, "namespaceSelector": $SYSTEM,
        "rules": [{"apiGroups": [""], "apiVersions": ["v1"], "operations": ["CREATE", "UPDATE", "DELETE"], "resources": ["pods", "services", "configmaps", "secrets"]},
                  {"apiGroups": ["apps"], "apiVersions": ["v1"], "operations": ["CREATE", "UPDATE", "DELETE"], "resources": ["deployments", "deployments/scale", "statefulsets", "daemonsets"]}]}]},
     {"apiVersion": "admissionregistration.k8s.io/v1", "kind": "ValidatingWebhookConfiguration",
      "metadata": {"name": "cert-manager-webhook", "uid": "7d0c4f0e-5a43-4a8e-9a55-0d6c1f1b2a04", "creationTimestamp": "2026-12-07T16:30:18Z"},
      "webhooks": [{"name": "webhook.cert-manager.io", "admissionReviewVersions": ["v1"],
        "clientConfig": {"service": {"name": "cert-manager-webhook", "namespace": "cert-manager", "path": "/validate", "port": 443}},
        "failurePolicy": "Fail", "matchPolicy": "Equivalent", "sideEffects": "None", "timeoutSeconds": 30,
        "namespaceSelector": {"matchExpressions": [{"key": "cert-manager.io/disable-validation", "operator": "NotIn", "values": ["true"]}]},
        "rules": [{"apiGroups": ["cert-manager.io", "acme.cert-manager.io"], "apiVersions": ["v1"], "operations": ["CREATE", "UPDATE"], "resources": ["*/*"]}]}]},
     {"apiVersion": "admissionregistration.k8s.io/v1", "kind": "ValidatingWebhookConfiguration",
      "metadata": {"name": "volume-guard", "uid": "7d0c4f0e-5a43-4a8e-9a55-0d6c1f1b2a13", "creationTimestamp": "2026-12-09T08:12:05Z"},
      "webhooks": [{"name": "validate.volume-guard.lookout.dev", "admissionReviewVersions": ["v1"],
        "clientConfig": {"service": {"name": "volume-guard", "namespace": "kube-system", "path": "/validate", "port": 443}},
        "failurePolicy": "Fail", "matchPolicy": "Equivalent", "sideEffects": "None", "timeoutSeconds": 5,
        "namespaceSelector": {"matchExpressions": [{"key": "kubernetes.io/metadata.name", "operator": "In", "values": ["media"]}]},
        "rules": [{"apiGroups": ["apps"], "apiVersions": ["v1"], "operations": ["CREATE", "UPDATE", "DELETE"], "resources": ["deployments", "statefulsets"]},
                  {"apiGroups": [""], "apiVersions": ["v1"], "operations": ["CREATE", "UPDATE", "DELETE"], "resources": ["persistentvolumeclaims"]}]},
       {"name": "validate-pods.volume-guard.lookout.dev", "admissionReviewVersions": ["v1"],
        "clientConfig": {"service": {"name": "volume-guard", "namespace": "kube-system", "path": "/validate-pods", "port": 443}},
        "failurePolicy": "Fail", "matchPolicy": "Equivalent", "sideEffects": "None", "timeoutSeconds": 5,
        "namespaceSelector": {"matchExpressions": [{"key": "kubernetes.io/metadata.name", "operator": "In", "values": ["media"]}]},
        "rules": [{"apiGroups": [""], "apiVersions": ["v1"], "operations": ["CREATE"], "resources": ["pods"]}]}]}]
    """

  private val POLICIES =
    """
    [{"apiVersion": "admissionregistration.k8s.io/v1", "kind": "ValidatingAdmissionPolicy",
      "metadata": {"name": "app-project", "uid": "7d0c4f0e-5a43-4a8e-9a55-0d6c1f1b2a05", "creationTimestamp": "2026-12-07T16:29:41Z"},
      "spec": {"failurePolicy": "Fail", "matchConstraints": {"resourceRules": [{"apiGroups": ["argoproj.io"], "apiVersions": ["*"], "operations": ["CREATE", "UPDATE"], "resources": ["applications"]}]},
        "validations": [{"expression": "object.spec.project != 'default'", "message": "an app names its own project"}]}},
     {"apiVersion": "admissionregistration.k8s.io/v1", "kind": "ValidatingAdmissionPolicy",
      "metadata": {"name": "node-role-labels", "uid": "7d0c4f0e-5a43-4a8e-9a55-0d6c1f1b2a06", "creationTimestamp": "2026-12-07T16:29:41Z"},
      "spec": {"failurePolicy": "Fail", "matchConstraints": {"resourceRules": [{"apiGroups": [""], "apiVersions": ["v1"], "operations": ["UPDATE"], "resources": ["nodes"]}]},
        "validations": [{"expression": "!has(object.metadata.labels) || !('node-role.kubernetes.io/control-plane' in object.metadata.labels) || has(oldObject.metadata.labels)", "message": "the control-plane role stays"}]}},
     {"apiVersion": "admissionregistration.k8s.io/v1", "kind": "ValidatingAdmissionPolicy",
      "metadata": {"name": "replica-limit", "uid": "7d0c4f0e-5a43-4a8e-9a55-0d6c1f1b2a07", "creationTimestamp": "2026-12-07T16:29:41Z"},
      "spec": {"failurePolicy": "Fail", "matchConstraints": {"resourceRules": [{"apiGroups": ["apps"], "apiVersions": ["v1"], "operations": ["CREATE", "UPDATE"], "resources": ["deployments", "deployments/scale"]}]},
        "validations": [{"expression": "!has(object.spec.replicas) || object.spec.replicas <= 5", "message": "at most 5 replicas"}]}}]
    """

  private val BINDINGS =
    """
    [{"apiVersion": "admissionregistration.k8s.io/v1", "kind": "ValidatingAdmissionPolicyBinding",
      "metadata": {"name": "app-project", "uid": "7d0c4f0e-5a43-4a8e-9a55-0d6c1f1b2a08", "creationTimestamp": "2026-12-07T16:29:41Z"},
      "spec": {"policyName": "app-project", "validationActions": ["Deny"]}},
     {"apiVersion": "admissionregistration.k8s.io/v1", "kind": "ValidatingAdmissionPolicyBinding",
      "metadata": {"name": "node-role-labels", "uid": "7d0c4f0e-5a43-4a8e-9a55-0d6c1f1b2a09", "creationTimestamp": "2026-12-07T16:29:41Z"},
      "spec": {"policyName": "node-role-labels", "validationActions": ["Deny"]}},
     {"apiVersion": "admissionregistration.k8s.io/v1", "kind": "ValidatingAdmissionPolicyBinding",
      "metadata": {"name": "replica-limit", "uid": "7d0c4f0e-5a43-4a8e-9a55-0d6c1f1b2a10", "creationTimestamp": "2026-12-07T16:29:41Z"},
      "spec": {"policyName": "replica-limit", "validationActions": ["Warn"], "matchResources": {"namespaceSelector": $SYSTEM}}}]
    """

  private fun service(name: String, uid: String, ip: String) =
    """
    {"apiVersion": "v1", "kind": "Service",
     "metadata": {"name": "$name", "namespace": "kube-system", "uid": "7d0c4f0e-5a43-4a8e-9a55-0d6c1f1b2a$uid", "creationTimestamp": "2026-12-07T16:29:40Z", "labels": {"app.kubernetes.io/name": "$name"}},
     "spec": {"clusterIP": "$ip", "clusterIPs": ["$ip"], "ports": [{"name": "https", "port": 443, "protocol": "TCP", "targetPort": 9443}], "selector": {"app.kubernetes.io/name": "$name"}, "type": "ClusterIP"},
     "status": {"loadBalancer": {}}}
    """

  /** The slice of a Service with one endpoint, [ready] or not. */
  private fun slice(service: String, suffix: String, uid: String, address: String, ready: Boolean) =
    """
    {"apiVersion": "discovery.k8s.io/v1", "kind": "EndpointSlice", "addressType": "IPv4",
     "metadata": {"name": "$service-$suffix", "namespace": "kube-system", "uid": "7d0c4f0e-5a43-4a8e-9a55-0d6c1f1b2a$uid", "creationTimestamp": "2026-12-07T16:29:41Z",
       "labels": {"kubernetes.io/service-name": "$service", "endpointslice.kubernetes.io/managed-by": "endpointslice-controller.k8s.io"}},
     "endpoints": [{"addresses": ["$address"], "conditions": {"ready": $ready, "serving": $ready, "terminating": false}, "nodeName": "worker-1"}],
     "ports": [{"name": "https", "port": 9443, "protocol": "TCP"}]}
    """

  private val parsed: Map<String, List<JsonObject>> by lazy {
    fun list(text: String) = (json.parseToJsonElement(text) as JsonArray).map { it as JsonObject }
    mapOf(
      "admissionregistration.k8s.io/v1/mutatingwebhookconfigurations" to list(MUTATING),
      "admissionregistration.k8s.io/v1/validatingwebhookconfigurations" to list(VALIDATING),
      "admissionregistration.k8s.io/v1/validatingadmissionpolicies" to list(POLICIES),
      "admissionregistration.k8s.io/v1/validatingadmissionpolicybindings" to list(BINDINGS),
      "v1/services" to listOf(service("policy-engine", "11", "10.104.18.201"), service("volume-guard", "14", "10.104.18.202"), service("image-mirror", "17", "10.104.18.203")).map { json.parseToJsonElement(it) as JsonObject },
      "discovery.k8s.io/v1/endpointslices" to
        listOf(slice("policy-engine", "x7k2p", "12", "10.244.2.31", ready = true), slice("volume-guard", "m4q8d", "15", "10.244.2.32", ready = false), slice("image-mirror", "p9w3z", "18", "10.244.2.33", ready = false)).map { json.parseToJsonElement(it) as JsonObject },
    )
  }

  /** [held], the capture's objects of [key], with the demo's admission objects of that list added. */
  fun list(key: String, held: List<JsonObject>?): List<JsonObject>? {
    held ?: return null
    return parsed[key]?.let { held + it } ?: held
  }

  /**
   * What the API server says of the write [method] asks at [path] when a webhook of the demo turns
   * it down: one that catches it, fails closed and has no ready endpoint, the mutating ones asked
   * first; null when the write goes through. [target] is what is written, its name empty for a
   * creation, and [lists] gives the objects of a list by `group/version/plural`.
   */
  fun refusal(method: String, path: String, target: AdmissionTarget, lists: (String) -> List<JsonObject>): String? {
    val op = (if (target.name.isEmpty()) AdmissionOp("CREATE") else Admission.opOf(method, path, target)) ?: return null
    val checks = listOf("mutatingwebhookconfigurations", "validatingwebhookconfigurations").flatMap { lists("${Admission.GROUP}/v1/$it") }.flatMap { Admission.webhooks(it) }
    val backends = admissionBackends(checks.mapNotNull { it.service }, lists("discovery.k8s.io/v1/endpointslices"))
    val namespaces =
      lists("v1/namespaces").associate { n ->
        val meta = n["metadata"] as? JsonObject
        val labels = meta?.get("labels") as? JsonObject
        meta.text("name").orEmpty() to labels?.keys.orEmpty().associateWith { labels.text(it).orEmpty() }
      }
    val placed = AdmissionRead(namespaceLabels = namespaces).placed(target)
    val down = checks.firstOrNull { Admission.state(it, backends) == AdmissionState.BLOCKS && Admission.match(it, placed, listOf(op))?.certain == true } ?: return null
    val service = down.service ?: return null
    return "Internal error occurred: failed calling webhook \"${down.name}\": failed to call webhook: Post \"https://${service.name}.${service.namespace}.svc:${service.port ?: 443}${service.path.orEmpty()}?timeout=${down.timeout ?: 10}s\": no endpoints available for service \"${service.name}\""
  }

  private fun JsonObject?.text(key: String): String? = (this?.get(key) as? JsonPrimitive)?.contentOrNull
}
