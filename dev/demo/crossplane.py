"""The Crossplane of the in-app demo, written by hand: the homelab lookout-demo runs none.

Everything here is made up, on the shape Crossplane 2 gives its objects. A definition,
`PublishedApp`, publishes an app of the homelab: its composition makes the app's HTTPRoute,
through an Object of the Kubernetes provider, and its OpenID client, in Keycloak. Three apps are
published this way. The client of Grafana cannot be made, so its PublishedApp is not ready. One
more client, Argo CD's, was made by no composite. The routes are those of the capture that Argo
CD does not manage; each gets the field manager that tells which Object applied it.

capture.py calls [add] on what it captured, the same at every run.
"""
import json
import uuid

GROUP = "platform.example.com"
KIND = "PublishedApp"
API = "apiextensions.crossplane.io"
PACKAGES = "pkg.crossplane.io"
KUBERNETES = "kubernetes.m.crossplane.io"
CLIENTS = "openidclient.keycloak.m.crossplane.io"
ROUTES = "gateway.networking.k8s.io/v1/httproutes"
CRDS = "apiextensions.k8s.io/v1/customresourcedefinitions"

VERBS = ["delete", "deletecollection", "get", "list", "patch", "create", "update", "watch"]
# The kinds the demo serves: group, version, kind, plural, whether they are in a namespace.
KINDS = [
    (API, "v2", "CompositeResourceDefinition", "compositeresourcedefinitions", False),
    (API, "v1", "Composition", "compositions", False),
    (API, "v1", "CompositionRevision", "compositionrevisions", False),
    (PACKAGES, "v1", "Provider", "providers", False),
    (PACKAGES, "v1", "ProviderRevision", "providerrevisions", False),
    (PACKAGES, "v1", "Function", "functions", False),
    (PACKAGES, "v1", "FunctionRevision", "functionrevisions", False),
    (PACKAGES, "v1", "Configuration", "configurations", False),
    (KUBERNETES, "v1alpha1", "Object", "objects", True),
    (CLIENTS, "v1alpha1", "Client", "clients", True),
    (GROUP, "v1alpha1", KIND, "publishedapps", True),
]

INSTALLED = "2026-11-02T09:14:00Z"
MADE = "2026-11-20T18:05:00Z"
BROKEN = "2026-12-07T15:52:00Z"
REVISION = "publishedapp-5f1c9d2"

# The apps published: namespace, name, what cannot be made of its client.
APPS = [
    ("media", "radarr", None),
    ("media", "sonarr", None),
    (
        "monitoring",
        "grafana",
        "create failed: async create failed: failed to create the resource: [{0 error sending POST request to "
        "https://sso.lab.example.com/admin/realms/lab/clients: 409 Conflict. Response body: "
        '{"errorMessage":"Client grafana already exists"}  []}]',
    ),
]

TEMPLATE = """\
{{- $app := .observed.composite.resource }}
apiVersion: kubernetes.m.crossplane.io/v1alpha1
kind: Object
metadata:
  annotations:
    gotemplating.fn.crossplane.io/composition-resource-name: route
spec:
  forProvider:
    manifest:
      apiVersion: gateway.networking.k8s.io/v1
      kind: HTTPRoute
      metadata:
        name: {{ $app.metadata.name }}
        namespace: {{ $app.metadata.namespace }}
      spec:
        hostnames: [{{ $app.spec.host }}]
---
apiVersion: openidclient.keycloak.m.crossplane.io/v1alpha1
kind: Client
metadata:
  annotations:
    gotemplating.fn.crossplane.io/composition-resource-name: oidc-client
spec:
  forProvider:
    realmId: lab
    clientId: {{ $app.metadata.name }}
    accessType: CONFIDENTIAL
"""


def condition(kind, reason, since, status="True", message=None):
    return {"type": kind, "status": status, "reason": reason, "lastTransitionTime": since, **({"message": message} if message else {})}


def meta(kind, name, namespace=None, created=MADE, **more):
    uid = str(uuid.uuid5(uuid.NAMESPACE_DNS, f"{kind}.{namespace or ''}.{name}.demo"))
    held = {"name": name, "uid": uid, "creationTimestamp": created, "generation": 1, "resourceVersion": str(4000 + int(uid[:4], 16) % 5000)}
    return {**held, **({"namespace": namespace} if namespace else {}), **more}


def package(kind, name, image, revision):
    """A provider or a function with its one revision, both healthy."""
    installed = {
        "apiVersion": f"{PACKAGES}/v1",
        "kind": kind,
        "metadata": meta(kind, name, created=INSTALLED),
        "spec": {"package": image, "packagePullPolicy": "IfNotPresent", "revisionActivationPolicy": "Automatic", "revisionHistoryLimit": 1},
        "status": {
            "conditions": [condition("Healthy", "HealthyPackageRevision", INSTALLED), condition("Installed", "ActivePackageRevision", INSTALLED)],
            "currentIdentifier": image,
            "currentRevision": revision,
        },
    }
    active = {
        "apiVersion": f"{PACKAGES}/v1",
        "kind": f"{kind}Revision",
        "metadata": meta(f"{kind}Revision", revision, created=INSTALLED, labels={"pkg.crossplane.io/package": name}, ownerReferences=[owner(installed)]),
        "spec": {"desiredState": "Active", "image": image, "revision": 1},
        "status": {
            "conditions": [
                condition("RuntimeHealthy", "HealthyPackageRevision", INSTALLED),
                condition("RevisionHealthy", "HealthyPackageRevision", INSTALLED),
                condition("RuntimeActive", "ActiveRuntime", INSTALLED),
            ]
        },
    }
    return installed, active


def owner(obj):
    return {"apiVersion": obj["apiVersion"], "kind": obj["kind"], "name": obj["metadata"]["name"], "uid": obj["metadata"]["uid"], "controller": True, "blockOwnerDeletion": True}


def client(name, namespace, problem=None, **more):
    """An OpenID client of Keycloak; one with a [problem] could not be made."""
    synced = condition("Synced", "ReconcileError", BROKEN, "False", problem) if problem else condition("Synced", "ReconcileSuccess", MADE)
    ready = condition("Ready", "Creating", BROKEN, "False") if problem else condition("Ready", "Available", MADE)
    metadata = more.pop("metadata", None) or meta("Client", name, namespace, annotations={"crossplane.io/external-name": str(uuid.uuid5(uuid.NAMESPACE_DNS, f"client.{name}.demo"))})
    return {
        "apiVersion": f"{CLIENTS}/v1alpha1",
        "kind": "Client",
        "metadata": metadata,
        "spec": {
            "forProvider": {"realmId": "lab", "clientId": name, "accessType": "CONFIDENTIAL", "standardFlowEnabled": True, "validRedirectUris": [f"https://{name}.lab.example.com/*"]},
            "initProvider": {},
            "managementPolicies": ["*"],
            "providerConfigRef": {"kind": "ClusterProviderConfig", "name": "keycloak"},
        },
        "status": {"conditions": [ready, synced], "atProvider": {} if problem else {"clientId": name, "enabled": True}},
    }


def published(namespace, name, problem, route):
    """A PublishedApp, the Object that applies its [route] and its client."""
    host = route["spec"]["hostnames"][0]
    app = {
        "apiVersion": f"{GROUP}/v1alpha1",
        "kind": KIND,
        "metadata": meta(KIND, name, namespace, finalizers=["composite.apiextensions.crossplane.io"], labels={"crossplane.io/composite": name}),
    }
    made = {"labels": {"crossplane.io/composite": name}, "ownerReferences": [owner(app)]}

    def part(resource, kind):
        return meta(kind, f"{name}-{uuid.uuid5(uuid.NAMESPACE_DNS, f'{resource}.{namespace}.{name}.demo').hex[:12]}", namespace, annotations={"crossplane.io/composition-resource-name": resource}, **made)

    manifest = {
        "apiVersion": route["apiVersion"],
        "kind": route["kind"],
        "metadata": {"name": name, "namespace": namespace},
        "spec": route["spec"],
    }
    wrapper = {
        "apiVersion": f"{KUBERNETES}/v1alpha1",
        "kind": "Object",
        "metadata": part("route", "Object"),
        "spec": {
            "forProvider": {"manifest": manifest},
            "managementPolicies": ["*"],
            "providerConfigRef": {"kind": "ClusterProviderConfig", "name": "in-cluster"},
            "readiness": {"policy": "SuccessfulCreate"},
            "watch": False,
        },
        "status": {"atProvider": {"manifest": manifest}, "conditions": [condition("Ready", "Available", MADE), condition("Synced", "ReconcileSuccess", MADE)]},
    }
    oidc = client(name, namespace, problem, metadata=part("oidc-client", "Client"))
    ready = condition("Ready", "Creating", BROKEN, "False", "Unready resources: oidc-client") if problem else condition("Ready", "Available", MADE)
    app["spec"] = {
        "host": host,
        "signIn": True,
        "crossplane": {
            "compositionRef": {"name": "publishedapp"},
            "compositionRevisionRef": {"name": REVISION},
            "compositionUpdatePolicy": "Automatic",
            "resourceRefs": [{"apiVersion": p["apiVersion"], "kind": p["kind"], "name": p["metadata"]["name"]} for p in (wrapper, oidc)],
        },
    }
    app["status"] = {"conditions": [condition("Synced", "ReconcileSuccess", MADE), ready, condition("Responsive", "WatchCircuitClosed", MADE)]}
    # What the Kubernetes provider leaves on what it applies: no owner, its name as the field manager.
    route["metadata"]["managedFields"] = [
        {"apiVersion": route["apiVersion"], "fieldsType": "FieldsV1", "fieldsV1": {"f:spec": {}}, "manager": f"provider-kubernetes/{wrapper['metadata']['name']}", "operation": "Apply", "time": MADE}
    ]
    return app, wrapper, oidc


def composition():
    """The composition of a PublishedApp, and the revision the apps follow."""
    spec = {
        "compositeTypeRef": {"apiVersion": f"{GROUP}/v1alpha1", "kind": KIND},
        "mode": "Pipeline",
        "pipeline": [
            {
                "step": "render",
                "functionRef": {"name": "function-go-templating"},
                "input": {"apiVersion": "gotemplating.fn.crossplane.io/v1beta1", "kind": "GoTemplate", "source": "Inline", "inline": {"template": TEMPLATE}},
            },
            {"step": "ready", "functionRef": {"name": "function-auto-ready"}},
        ],
    }
    made = {"apiVersion": f"{API}/v1", "kind": "Composition", "metadata": meta("Composition", "publishedapp", created=INSTALLED), "spec": spec}
    revision = {
        "apiVersion": f"{API}/v1",
        "kind": "CompositionRevision",
        "metadata": meta("CompositionRevision", REVISION, created=INSTALLED, labels={"crossplane.io/composition-name": "publishedapp"}, ownerReferences=[owner(made)]),
        "spec": {**spec, "revision": 1},
        "status": {"conditions": [condition("ValidPipeline", "ValidPipeline", INSTALLED)]},
    }
    return made, revision


def definition():
    schema = {
        "type": "object",
        "properties": {
            "spec": {
                "type": "object",
                "required": ["host"],
                "properties": {
                    "host": {"type": "string", "description": "The name the app answers at."},
                    "signIn": {"type": "boolean", "default": True, "description": "Whether the app asks for a sign-in, through a client of its own in Keycloak."},
                },
            }
        },
    }
    return {
        "apiVersion": f"{API}/v2",
        "kind": "CompositeResourceDefinition",
        "metadata": meta("CompositeResourceDefinition", f"publishedapps.{GROUP}", created=INSTALLED),
        "spec": {
            "defaultCompositeDeletePolicy": "Background",
            "defaultCompositionUpdatePolicy": "Automatic",
            "group": GROUP,
            "names": {"kind": KIND, "plural": "publishedapps"},
            "scope": "Namespaced",
            "versions": [{"name": "v1alpha1", "referenceable": True, "served": True, "schema": {"openAPIV3Schema": schema}}],
        },
        "status": {
            "conditions": [condition("Established", "WatchingCompositeResource", INSTALLED)],
            "controllers": {"compositeResourceClaimType": {"apiVersion": "", "kind": ""}, "compositeResourceType": {"apiVersion": f"{GROUP}/v1alpha1", "kind": KIND}},
        },
    }


def crd(group, version, kind, plural, namespaced):
    """The CRD of a kind of [KINDS]. Crossplane writes that of the composites from their definition; schemas.py has the schemas of the others."""
    names = {"kind": kind, "listKind": f"{kind}List", "plural": plural, "singular": kind.lower()}
    served = {"name": version, "served": True, "storage": True}
    if group == GROUP:
        served["schema"] = {"openAPIV3Schema": composite_schema()}
    return {
        "apiVersion": "apiextensions.k8s.io/v1",
        "kind": "CustomResourceDefinition",
        "metadata": meta("CustomResourceDefinition", f"{plural}.{group}", created=INSTALLED),
        "spec": {"group": group, "names": names, "scope": "Namespaced" if namespaced else "Cluster", "versions": [served]},
        "status": {
            "acceptedNames": names,
            "conditions": [
                condition("NamesAccepted", "NoConflicts", INSTALLED, message="no conflicts found"),
                condition("Established", "InitialNamesAccepted", INSTALLED, message="the initial names have been accepted"),
            ],
            "storedVersions": [version],
        },
    }


def composite_schema():
    """The schema of a PublishedApp: that of its definition, with the fields Crossplane adds to every composite."""
    schema = json.loads(json.dumps(definition()["spec"]["versions"][0]["schema"]["openAPIV3Schema"]))
    name = {"type": "object", "required": ["name"], "properties": {"name": {"type": "string"}}}
    ref = {"type": "object", "required": ["apiVersion", "kind"], "properties": {k: {"type": "string"} for k in ("apiVersion", "kind", "name", "namespace")}}
    schema["properties"]["spec"]["properties"]["crossplane"] = {
        "type": "object",
        "description": "Configures how Crossplane will reconcile this composite resource",
        "properties": {
            "compositionRef": name,
            "compositionRevisionRef": name,
            "compositionUpdatePolicy": {"type": "string", "enum": ["Automatic", "Manual"]},
            "resourceRefs": {"type": "array", "items": ref},
        },
    }
    texts = {k: {"type": "string"} for k in ("lastTransitionTime", "message", "reason", "status", "type")}
    texts["lastTransitionTime"]["format"] = "date-time"
    said = {"type": "object", "required": ["lastTransitionTime", "reason", "status", "type"], "properties": texts}
    schema["properties"]["status"] = {"type": "object", "properties": {"conditions": {"type": "array", "description": "Conditions of the resource.", "items": said}}}
    return schema


def discovery(data, kinds):
    """The groups of [kinds] in both discovery documents, the preferred version first."""
    aggregated = data["aggregated"]["/apis"]["items"]
    groups = data["documents"]["/apis"]["groups"]
    names = list(dict.fromkeys(k[0] for k in kinds))
    aggregated[:] = [g for g in aggregated if g["metadata"]["name"] not in names]
    groups[:] = [g for g in groups if g["name"] not in names]
    for name in names:
        versions = list(dict.fromkeys(k[1] for k in kinds if k[0] == name))
        shown = []
        for version in versions:
            resources = []
            for group, v, kind, plural, namespaced in kinds:
                if (group, v) != (name, version):
                    continue
                kind_of = {"group": group, "kind": kind, "version": version}
                resources.append(
                    {
                        "resource": plural,
                        "responseKind": kind_of,
                        "scope": "Namespaced" if namespaced else "Cluster",
                        "singularResource": kind.lower(),
                        "subresources": [{"responseKind": kind_of, "subresource": "status", "verbs": ["get", "patch", "update"]}],
                        "verbs": VERBS,
                    }
                )
            shown.append({"freshness": "Current", "resources": resources, "version": version})
        aggregated.append({"metadata": {"name": name}, "versions": shown})
        served = [{"groupVersion": f"{name}/{v}", "version": v} for v in versions]
        groups.append({"name": name, "preferredVersion": served[0], "versions": served})


def add(data):
    lists = data["lists"]
    held = {f"{group}/{version}/{plural}": [] for group, version, _, plural, _ in KINDS}
    routes = {(r["metadata"]["namespace"], r["metadata"]["name"]): r for r in lists[ROUTES]}

    def keep(obj):
        plural = next(p for g, v, k, p, _ in KINDS if obj["kind"] == k and obj["apiVersion"] == f"{g}/{v}")
        held[f"{obj['apiVersion']}/{plural}"].append(obj)

    keep(definition())
    for obj in composition():
        keep(obj)
    for kind, name, image, revision in (
        ("Provider", "provider-kubernetes", "xpkg.crossplane.io/crossplane-contrib/provider-kubernetes:v1.2.1", "provider-kubernetes-8a1f3c5d7e9b"),
        ("Provider", "provider-keycloak", "xpkg.crossplane.io/crossplane-contrib/provider-keycloak:v2.18.0", "provider-keycloak-2b4d6f8a0c1e"),
        ("Function", "function-go-templating", "xpkg.crossplane.io/crossplane-contrib/function-go-templating:v0.11.4", "function-go-templating-3c5e7a9b1d2f"),
        ("Function", "function-auto-ready", "xpkg.crossplane.io/crossplane-contrib/function-auto-ready:v0.6.0", "function-auto-ready-4d6f8b0a2c3e"),
    ):
        for obj in package(kind, name, image, revision):
            keep(obj)
    for namespace, name, problem in APPS:
        for obj in published(namespace, name, problem, routes[(namespace, name)]):
            keep(obj)
    keep(client("argocd", "argocd"))
    lists.update(json.loads(json.dumps(held)))
    made = [crd(*k) for k in KINDS]
    names = {c["metadata"]["name"] for c in made}
    lists[CRDS] = sorted([c for c in lists[CRDS] if c["metadata"]["name"] not in names] + made, key=lambda c: c["metadata"]["name"])
    discovery(data, KINDS)
    return data
