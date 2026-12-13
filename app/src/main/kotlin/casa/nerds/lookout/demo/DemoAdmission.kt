package casa.nerds.lookout.demo

import casa.nerds.lookout.store.AdmissionDesign
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Admission webhooks and policies for the demo cluster, for the design study of #212: a policy
 * engine whose webhooks catch pods, workloads, Services, ConfigMaps and Secrets outside the
 * system namespaces (its Service down while [AdmissionDesign.demoDown] says so), cert-manager's
 * own webhooks, and three policies (Argo CD apps, Nodes, Deployments). Temporary, as the switch.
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
        "rules": [{"apiGroups": ["cert-manager.io"], "apiVersions": ["v1"], "operations": ["CREATE"], "resources": ["certificaterequests"]}]}]}]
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
        "rules": [{"apiGroups": ["cert-manager.io", "acme.cert-manager.io"], "apiVersions": ["v1"], "operations": ["CREATE", "UPDATE"], "resources": ["*/*"]}]}]}]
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

  private val SERVICE =
    """
    {"apiVersion": "v1", "kind": "Service",
     "metadata": {"name": "policy-engine", "namespace": "kube-system", "uid": "7d0c4f0e-5a43-4a8e-9a55-0d6c1f1b2a11", "creationTimestamp": "2026-12-07T16:29:40Z", "labels": {"app.kubernetes.io/name": "policy-engine"}},
     "spec": {"clusterIP": "10.104.18.201", "clusterIPs": ["10.104.18.201"], "ports": [{"name": "https", "port": 443, "protocol": "TCP", "targetPort": 9443}], "selector": {"app.kubernetes.io/name": "policy-engine"}, "type": "ClusterIP"},
     "status": {"loadBalancer": {}}}
    """

  private fun slice(ready: Boolean) =
    """
    {"apiVersion": "discovery.k8s.io/v1", "kind": "EndpointSlice", "addressType": "IPv4",
     "metadata": {"name": "policy-engine-x7k2p", "namespace": "kube-system", "uid": "7d0c4f0e-5a43-4a8e-9a55-0d6c1f1b2a12", "creationTimestamp": "2026-12-07T16:29:41Z",
       "labels": {"kubernetes.io/service-name": "policy-engine", "endpointslice.kubernetes.io/managed-by": "endpointslice-controller.k8s.io"}},
     "endpoints": [{"addresses": ["10.244.2.31"], "conditions": {"ready": $ready, "serving": $ready, "terminating": false}, "nodeName": "worker-1"}],
     "ports": [{"name": "https", "port": 9443, "protocol": "TCP"}]}
    """

  private val parsed: Map<String, List<JsonObject>> by lazy {
    fun list(text: String) = (json.parseToJsonElement(text) as JsonArray).map { it as JsonObject }
    mapOf(
      "admissionregistration.k8s.io/v1/mutatingwebhookconfigurations" to list(MUTATING),
      "admissionregistration.k8s.io/v1/validatingwebhookconfigurations" to list(VALIDATING),
      "admissionregistration.k8s.io/v1/validatingadmissionpolicies" to list(POLICIES),
      "admissionregistration.k8s.io/v1/validatingadmissionpolicybindings" to list(BINDINGS),
      "v1/services" to listOf(json.parseToJsonElement(SERVICE) as JsonObject),
    )
  }

  private val slices: Map<Boolean, JsonObject> by lazy { listOf(true, false).associateWith { json.parseToJsonElement(slice(it)) as JsonObject } }

  /** [held], the capture's objects of [key], with the demo's admission objects of that list added. */
  fun list(key: String, held: List<JsonObject>?): List<JsonObject>? {
    held ?: return null
    if (key == "discovery.k8s.io/v1/endpointslices") return held + slices.getValue(!AdmissionDesign.demoDown.value)
    return parsed[key]?.let { held + it } ?: held
  }
}
