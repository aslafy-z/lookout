"""What cert-manager asks an ACME authority for in the in-app demo, written by hand: the homelab lookout-demo reaches none.

The certificate of the MQTT broker is not renewed: its last request made an Order, and the Challenge
of its one name fails, as its DNS record is never seen. capture.py calls [add] on what it captured,
the same at every run.
"""
import json
import uuid

GROUP = "acme.cert-manager.io"
CERTS = "cert-manager.io"
NAME = "mqtt"
HOST = "mqtt.lab.example.com"
REQUEST = f"{NAME}-3"
ORDER = f"{REQUEST}-1041887230"
CHALLENGE = f"{ORDER}-2210944817"
ISSUER = {"group": CERTS, "kind": "ClusterIssuer", "name": "letsencrypt"}
SAID = f'DNS record for "{HOST}" not yet propagated'
ASKED = "2026-12-07T11:20:57Z"
FAILED = "2026-12-07T11:30:57Z"

VERBS = ["delete", "deletecollection", "get", "list", "patch", "create", "update", "watch"]
KINDS = [("Challenge", "challenges"), ("Order", "orders")]


def meta(kind, name, namespace, owner):
    uid = str(uuid.uuid5(uuid.NAMESPACE_DNS, f"{kind}.{namespace}.{name}.demo"))
    return {
        "name": name,
        "namespace": namespace,
        "uid": uid,
        "creationTimestamp": ASKED,
        "generation": 1,
        "resourceVersion": str(4000 + int(uid[:4], 16) % 5000),
        "ownerReferences": [{"apiVersion": owner["apiVersion"], "kind": owner["kind"], "name": owner["metadata"]["name"], "uid": owner["metadata"]["uid"], "controller": True, "blockOwnerDeletion": True}],
    }


def discovery(data):
    """The group in both discovery documents."""
    aggregated = data["aggregated"]["/apis"]["items"]
    groups = data["documents"]["/apis"]["groups"]
    aggregated[:] = [g for g in aggregated if g["metadata"]["name"] != GROUP]
    groups[:] = [g for g in groups if g["name"] != GROUP]
    resources = []
    for kind, plural in KINDS:
        kind_of = {"group": GROUP, "kind": kind, "version": "v1"}
        resources.append(
            {
                "resource": plural,
                "responseKind": kind_of,
                "scope": "Namespaced",
                "singularResource": kind.lower(),
                "subresources": [{"responseKind": kind_of, "subresource": "status", "verbs": ["get", "patch", "update"]}],
                "verbs": VERBS,
            }
        )
    aggregated.append({"metadata": {"name": GROUP}, "versions": [{"freshness": "Current", "resources": resources, "version": "v1"}]})
    served = {"groupVersion": f"{GROUP}/v1", "version": "v1"}
    groups.append({"name": GROUP, "preferredVersion": served, "versions": [served]})


def condition(kind, status, reason, message, since):
    return {"type": kind, "status": status, "reason": reason, "message": message, "lastTransitionTime": since}


def add(data):
    lists = data["lists"]
    certificate = next(c for c in lists[f"{CERTS}/v1/certificates"] if c["metadata"]["name"] == NAME)
    namespace = certificate["metadata"]["namespace"]
    request = {
        "apiVersion": f"{CERTS}/v1",
        "kind": "CertificateRequest",
        "metadata": {**meta("CertificateRequest", REQUEST, namespace, certificate), "annotations": {"cert-manager.io/certificate-name": NAME, "cert-manager.io/certificate-revision": "3"}},
        "spec": {"duration": "2160h", "issuerRef": ISSUER, "usages": ["digital signature", "key encipherment"], "username": "system:serviceaccount:cert-manager:cert-manager"},
        "status": {
            "conditions": [
                condition("Approved", "True", CERTS, "Certificate request has been approved by cert-manager.io", ASKED),
                condition("Ready", "False", "Failed", f'Failed to wait for order resource "{ORDER}" to become ready: order is in "errored" state: {SAID}', FAILED),
            ],
            "failureTime": FAILED,
        },
    }
    order = {
        "apiVersion": f"{GROUP}/v1",
        "kind": "Order",
        "metadata": meta("Order", ORDER, namespace, request),
        "spec": {"dnsNames": [HOST], "issuerRef": ISSUER},
        "status": {"state": "errored", "reason": SAID, "failureTime": FAILED},
    }
    challenge = {
        "apiVersion": f"{GROUP}/v1",
        "kind": "Challenge",
        "metadata": meta("Challenge", CHALLENGE, namespace, order),
        "spec": {
            "authorizationURL": "https://acme-v02.api.letsencrypt.org/acme/authz/1234567/8901",
            "dnsName": HOST,
            "issuerRef": ISSUER,
            "solver": {"dns01": {"cloudflare": {"apiTokenSecretRef": {"key": "token", "name": "cloudflare-api-token"}}}},
            "type": "DNS-01",
            "url": "https://acme-v02.api.letsencrypt.org/acme/chall/1234567/8901/abc",
            "wildcard": False,
        },
        "status": {"presented": False, "processing": False, "state": "errored", "reason": SAID},
    }
    requests = f"{CERTS}/v1/certificaterequests"
    lists[requests] = [r for r in lists[requests] if r["metadata"]["name"] != REQUEST] + [request]
    lists[f"{GROUP}/v1/orders"] = [order]
    lists[f"{GROUP}/v1/challenges"] = [challenge]
    data["lists"] = json.loads(json.dumps(lists))
    discovery(data)
    return data
