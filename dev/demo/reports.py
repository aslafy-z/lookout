"""The policy reports of the in-app demo, written by hand: the homelab lookout-demo runs no policy engine.

Everything here is made up, on the shape Kyverno gives its reports: one per object, named by its
uid, with a result per policy. What they say is true of the objects: Frigate has no probe and may
run as root, and the machine learning of Immich follows every policy.

capture.py calls [add] on what it captured, the same at every run.
"""
from crossplane import discovery, meta

ENGINE = "kyverno.io"
REPORTS = "wgpolicyk8s.io"
SCANNED = 1796661600

# The kinds the demo serves: group, version, kind, plural, whether they are in a namespace.
KINDS = [
    (ENGINE, "v1", "ClusterPolicy", "clusterpolicies", False),
    (ENGINE, "v1", "Policy", "policies", True),
    (REPORTS, "v1alpha2", "PolicyReport", "policyreports", True),
    (REPORTS, "v1alpha2", "ClusterPolicyReport", "clusterpolicyreports", False),
]

# The policies: name, rule, severity, whether it counts, what it asks for, the pattern of a pod's spec.
POLICIES = [
    ("disallow-host-namespaces", "host-namespaces", "high", True, "The namespaces of the host are not shared.", {"=(hostPID)": "false", "=(hostIPC)": "false"}),
    ("disallow-latest-tag", "require-image-tag", "medium", True, "An image has a tag, and not latest.", {"containers": [{"image": "!*:latest"}]}),
    ("require-memory-limits", "validate-limits", "medium", True, "A container has a memory limit.", {"containers": [{"resources": {"limits": {"memory": "?*"}}}]}),
    ("require-pod-probes", "validate-probes", "medium", True, "A container has a readiness probe.", {"containers": [{"readinessProbe": {"periodSeconds": ">0"}}]}),
    ("require-run-as-nonroot", "run-as-non-root", "low", False, "A container does not run as root.", {"securityContext": {"runAsNonRoot": True}}),
]

# What each app does not follow; one the engine reports on follows the others.
APPS = {
    ("home", "frigate"): {
        "require-pod-probes": "/spec/template/spec/containers/0/readinessProbe/",
        "require-run-as-nonroot": "/spec/template/spec/securityContext/runAsNonRoot/",
    },
    ("media", "immich-machine-learning"): {},
}


def policy(name, rule, severity, scored, asks, pattern):
    notes = {"policies.kyverno.io/severity": severity, "policies.kyverno.io/description": asks, **({} if scored else {"policies.kyverno.io/scored": "false"})}
    return {
        "apiVersion": f"{ENGINE}/v1",
        "kind": "ClusterPolicy",
        "metadata": meta("ClusterPolicy", name, annotations=notes),
        "spec": {
            "admission": True,
            "background": True,
            "rules": [
                {
                    "name": rule,
                    "match": {"any": [{"resources": {"kinds": ["Pod"]}}]},
                    "validate": {"failureAction": "Audit", "message": asks, "pattern": {"spec": pattern}},
                }
            ],
        },
        "status": {"conditions": [{"lastTransitionTime": "2026-11-20T18:05:00Z", "message": "Ready", "reason": "Succeeded", "status": "True", "type": "Ready"}]},
    }


def result(name, rule, severity, scored, asks, broken):
    """What the engine says of a workload by the rule it made of [rule] for the kinds that make pods."""
    rule = f"autogen-{rule}"
    state = "pass" if broken is None else "fail" if scored else "warn"
    message = f"validation rule '{rule}' passed." if broken is None else f"validation error: {asks} rule {rule} failed at path {broken}"
    return {"message": message, "policy": name, "result": state, "rule": rule, "scored": scored, "severity": severity, "source": "kyverno", "timestamp": {"nanos": 0, "seconds": SCANNED}}


def report(deployment, breaks):
    about = {"apiVersion": "apps/v1", "kind": "Deployment", "name": deployment["metadata"]["name"], "uid": deployment["metadata"]["uid"]}
    results = [result(name, rule, severity, scored, asks, breaks.get(name)) for name, rule, severity, scored, asks, _ in POLICIES]
    return {
        "apiVersion": f"{REPORTS}/v1alpha2",
        "kind": "PolicyReport",
        "metadata": {
            **meta("PolicyReport", about["uid"], deployment["metadata"]["namespace"], created=deployment["metadata"]["creationTimestamp"]),
            "labels": {"app.kubernetes.io/managed-by": "kyverno"},
            "ownerReferences": [about],
        },
        "results": results,
        "scope": {**about, "namespace": deployment["metadata"]["namespace"]},
        "summary": {state: sum(r["result"] == state for r in results) for state in ("error", "fail", "pass", "skip", "warn")},
    }


def add(data):
    lists = data["lists"]
    lists.update({f"{group}/{version}/{plural}": [] for group, version, _, plural, _ in KINDS})
    lists[f"{ENGINE}/v1/clusterpolicies"] = [policy(*p) for p in POLICIES]
    apps = {(d["metadata"]["namespace"], d["metadata"]["name"]): d for d in lists["apps/v1/deployments"]}
    lists[f"{REPORTS}/v1alpha2/policyreports"] = [report(apps[app], breaks) for app, breaks in APPS.items()]
    discovery(data, KINDS)
    return data
