"""The Argo Rollouts of the in-app demo, written by hand: the homelab lookout-demo runs no such controller.

Everything here is made up, on the shape Argo Rollouts 1.11 gives its objects. `notifier`, which
sends the notifications of the homelab, runs as a Rollout of two pods. Its update to 1.6.0 gave
the new version one of them, half of the work, and waits there for a person, while an AnalysisRun
measures how many notifications arrive.

capture.py calls [add] on what it captured, the same at every run.
"""
import hashlib

from crossplane import VERBS, meta

API = "argoproj.io/v1alpha1"
GROUP, VERSION = API.split("/")
NAME, NAMESPACE = "notifier", "home"
IMAGE = "forge.example/homelab/notifier"
TEMPLATE = "delivered"
LABELS = {"app.kubernetes.io/instance": NAME, "app.kubernetes.io/name": NAME}
HASH = "rollouts-pod-template-hash"
ARGS = [{"name": "app", "value": NAME}]

# The kinds it adds to the group, which it shares with Argo CD: kind, plural, short name, whether they are in a namespace.
KINDS = [
    ("AnalysisRun", "analysisruns", "ar", True),
    ("AnalysisTemplate", "analysistemplates", "at", True),
    ("ClusterAnalysisTemplate", "clusteranalysistemplates", "cat", False),
    ("Experiment", "experiments", "exp", True),
    ("Rollout", "rollouts", "ro", True),
]

INSTALLED = "2026-12-07T16:30:46Z"
UPDATED = "2026-12-07T16:33:00Z"
PAUSED = "2026-12-07T16:33:04Z"

# Each version, the oldest first: revision, tag, the hash of its pod template, when it was made, and its one
# pod: the end of its name, its machine, its address, when it was ready, its CPU and memory in use.
VERSIONS = [
    (1, "1.5.2", "6c9f7d58b4", INSTALLED, ("k7x2m", "worker-3", "10.244.6.41", "2026-12-07T16:30:50Z", "3120447n", "31840Ki")),
    (2, "1.6.0", "7b84c6f9d5", UPDATED, ("w4n9t", "worker-1", "10.244.3.41", PAUSED, "3544102n", "34212Ki")),
]
NEW = VERSIONS[-1][2]
RUN = f"{NAME}-{NEW}-2"

# The share of the notifications that arrived, measured every two minutes since the update.
SHARES = [("16:33:01", "0.9984"), ("16:35:01", "0.9991"), ("16:37:01", "0.9979"), ("16:39:01", "0.9988"), ("16:41:01", "0.9992")]
QUERY = """\
sum(rate(notifier_sent_total{app="{{args.app}}",result="ok"}[5m]))
/
sum(rate(notifier_sent_total{app="{{args.app}}"}[5m]))"""
METRIC = {
    "name": TEMPLATE,
    "interval": "2m",
    "successCondition": "result[0] >= 0.95",
    "failureLimit": 2,
    "provider": {"prometheus": {"address": "https://prometheus.lab.example.com", "query": QUERY}},
}

# What the controller tells of the update: when, its reason, its words.
EVENTS = [
    ("16:33:00", "RolloutUpdated", "Rollout updated to revision 2"),
    ("16:33:00", "NewReplicaSetCreated", f"Created ReplicaSet {NAME}-{NEW} (revision 2)"),
    ("16:33:00", "RolloutNotCompleted", f"Rollout not completed, started update to revision 2 ({NEW})"),
    ("16:33:04", "RolloutStepCompleted", "Rollout step 1/2 completed (setWeight: 50)"),
    ("16:33:04", "RolloutPaused", "Rollout is paused (CanaryPauseStep)"),
]

# What a pod writes: seconds after it was ready, the line.
LINES = [
    (0, 'level=info msg="notifier {tag} started" channels=phone,mail'),
    (1, 'level=info msg="connected to the broker" address=mosquitto.home:1883'),
    (1, 'level=info msg="waiting for notifications" topic=notify/#'),
    (47, 'level=info msg="sent" channel=phone title="Washing machine done" took=184ms'),
    (163, 'level=info msg="sent" channel=phone title="Garage door open for 10 min" took=171ms'),
    (322, 'level=info msg="sent" channel=mail title="Backup of the photos done" took=402ms'),
]


def owner(obj):
    m = obj["metadata"]
    return {"apiVersion": obj["apiVersion"], "blockOwnerDeletion": True, "controller": True, "kind": obj["kind"], "name": m["name"], "uid": m["uid"]}


def condition(kind, status, reason, message, since):
    return {"lastTransitionTime": since, "lastUpdateTime": since, "message": message, "reason": reason, "status": status, "type": kind}


def pod_spec(tag):
    return {
        "containers": [
            {
                "image": f"{IMAGE}:{tag}",
                "imagePullPolicy": "IfNotPresent",
                "name": NAME,
                "env": [{"name": "BROKER", "value": "mosquitto.home:1883"}],
                "ports": [{"containerPort": 9090, "name": "metrics", "protocol": "TCP"}],
                "readinessProbe": {"failureThreshold": 3, "httpGet": {"path": "/ready", "port": "metrics", "scheme": "HTTP"}, "periodSeconds": 10, "successThreshold": 1, "timeoutSeconds": 1},
                "resources": {"limits": {"memory": "128Mi"}, "requests": {"cpu": "20m", "memory": "64Mi"}},
                "terminationMessagePath": "/dev/termination-log",
                "terminationMessagePolicy": "File",
            }
        ],
        "dnsPolicy": "ClusterFirst",
        "restartPolicy": "Always",
        "schedulerName": "default-scheduler",
        "securityContext": {},
        "terminationGracePeriodSeconds": 30,
    }


def rollout():
    revision, tag, _, _, _ = VERSIONS[-1]
    return {
        "apiVersion": API,
        "kind": "Rollout",
        "metadata": {**meta("Rollout", NAME, NAMESPACE, INSTALLED, annotations={"rollout.argoproj.io/revision": str(revision)}, labels=LABELS), "generation": 2},
        "spec": {
            "replicas": len(VERSIONS),
            "revisionHistoryLimit": 3,
            "selector": {"matchLabels": LABELS},
            "strategy": {
                "canary": {
                    "analysis": {"args": ARGS, "templates": [{"templateName": TEMPLATE}]},
                    "maxSurge": 1,
                    "maxUnavailable": 0,
                    "steps": [{"setWeight": 50}, {"pause": {}}],
                }
            },
            "template": {"metadata": {"labels": LABELS}, "spec": pod_spec(tag)},
        },
        "status": {
            "HPAReplicas": 2,
            "availableReplicas": 2,
            "blueGreen": {},
            "canary": {"currentBackgroundAnalysisRunStatus": {"name": RUN, "status": "Running"}},
            "conditions": [
                condition("Available", "True", "AvailableReason", "Rollout has minimum availability", "2026-12-07T16:30:50Z"),
                condition("Healthy", "False", "RolloutHealthy", "Rollout is not healthy", UPDATED),
                condition("Completed", "False", "RolloutCompleted", "RolloutCompleted", UPDATED),
                condition("Progressing", "Unknown", "RolloutPaused", "Rollout is paused", PAUSED),
                condition("Paused", "True", "RolloutPaused", "Rollout is paused", PAUSED),
            ],
            "controllerPause": True,
            "currentPodHash": NEW,
            "currentStepIndex": 1,
            "duration": {"rolloutStartedAt": UPDATED},
            "message": "CanaryPauseStep",
            "observedGeneration": "2",
            "pauseConditions": [{"reason": "CanaryPauseStep", "startTime": PAUSED}],
            "phase": "Paused",
            "readyReplicas": 2,
            "replicas": 2,
            "selector": ",".join(f"{k}={v}" for k, v in LABELS.items()),
            "stableRS": VERSIONS[0][2],
            "updatedReplicas": 1,
        },
    }


def replica_set(of, version):
    revision, tag, made_of, made, _ = version
    labels = {**LABELS, HASH: made_of}
    return {
        "apiVersion": "apps/v1",
        "kind": "ReplicaSet",
        "metadata": meta(
            "ReplicaSet",
            f"{NAME}-{made_of}",
            NAMESPACE,
            made,
            annotations={"rollout.argoproj.io/desired-replicas": "2", "rollout.argoproj.io/revision": str(revision)},
            labels=labels,
            ownerReferences=[owner(of)],
        ),
        "spec": {"replicas": 1, "selector": {"matchLabels": labels}, "template": {"metadata": {"labels": labels}, "spec": pod_spec(tag)}},
        "status": {"availableReplicas": 1, "fullyLabeledReplicas": 1, "observedGeneration": 1, "readyReplicas": 1, "replicas": 1},
    }


def pod(of, version, node):
    _, tag, _, made, (end, machine, address, ready, _, _) = version
    spec = pod_spec(tag)
    container = spec["containers"][0]
    asked = container["resources"]
    zone = node["metadata"]["labels"]["topology.kubernetes.io/zone"]
    host = next(a["address"] for a in node["status"]["addresses"] if a["type"] == "InternalIP")
    digest = hashlib.sha256(container["image"].encode()).hexdigest()
    name = f"{of['metadata']['name']}-{end}"
    return {
        "apiVersion": "v1",
        "kind": "Pod",
        "metadata": meta(
            "Pod",
            name,
            NAMESPACE,
            made,
            generateName=f"{of['metadata']['name']}-",
            labels={**of["metadata"]["labels"], "topology.kubernetes.io/zone": zone},
            ownerReferences=[owner(of)],
        ),
        "spec": {
            **spec,
            "enableServiceLinks": True,
            "nodeName": machine,
            "preemptionPolicy": "PreemptLowerPriority",
            "priority": 0,
            "serviceAccount": "default",
            "serviceAccountName": "default",
            "tolerations": [{"effect": "NoExecute", "key": f"node.kubernetes.io/{state}", "operator": "Exists", "tolerationSeconds": 300} for state in ("not-ready", "unreachable")],
        },
        "status": {
            "conditions": [
                {"lastProbeTime": None, "lastTransitionTime": since, "observedGeneration": 1, "status": "True", "type": kind}
                for kind, since in (("PodReadyToStartContainers", ready), ("Initialized", made), ("Ready", ready), ("ContainersReady", ready), ("PodScheduled", made))
            ],
            "containerStatuses": [
                {
                    "allocatedResources": asked["requests"],
                    "containerID": f"containerd://{hashlib.sha256(name.encode()).hexdigest()}",
                    "image": container["image"],
                    "imageID": f"{IMAGE}@sha256:{digest}",
                    "lastState": {},
                    "name": NAME,
                    "ready": True,
                    "resources": asked,
                    "restartCount": 0,
                    "started": True,
                    "state": {"running": {"startedAt": ready}},
                }
            ],
            "hostIP": host,
            "hostIPs": [{"ip": host}],
            "observedGeneration": 1,
            "phase": "Running",
            "podIP": address,
            "podIPs": [{"ip": address}],
            "qosClass": "Burstable",
            "startTime": made,
        },
    }


def usage(of, version, captured_at):
    _, _, _, _, (_, _, _, _, cpu, memory) = version
    m = of["metadata"]
    return {
        "apiVersion": "metrics.k8s.io/v1beta1",
        "containers": [{"name": NAME, "usage": {"cpu": cpu, "memory": memory}}],
        "kind": "PodMetrics",
        "metadata": {"creationTimestamp": captured_at, "labels": m["labels"], "name": m["name"], "namespace": NAMESPACE},
        "timestamp": captured_at,
        "window": "15.21s",
    }


def row(of, captured_at):
    """The line of a pod in the table the API server makes of the pods."""
    m, status = of["metadata"], of["status"]
    minutes = (seconds(captured_at) - seconds(m["creationTimestamp"])) // 60
    cells = [m["name"], "1/1", "Running", "0", f"{minutes}m", status["podIP"], of["spec"]["nodeName"], "<none>", "<none>"]
    return {"cells": cells, "name": m["name"], "namespace": NAMESPACE}


def seconds(time):
    hours, minutes, rest = time[11:19].split(":")
    return int(hours) * 3600 + int(minutes) * 60 + int(rest)


def lines(version):
    _, tag, _, _, (end, _, _, ready, _, _) = version
    out = []
    for i, (after, line) in enumerate(LINES):
        at = seconds(ready) + after
        clock = f"{at // 3600:02}:{at // 60 % 60:02}:{at % 60:02}"
        fraction = 120_000 * (i + 1) + int(hashlib.sha256(f"{end}{i}".encode()).hexdigest()[:6], 16) % 90_000
        out.append(f"{ready[:11]}{clock}.{fraction}000Z {line.format(tag=tag)}")
    return "\n".join(out) + "\n"


def analysis_template():
    return {
        "apiVersion": API,
        "kind": "AnalysisTemplate",
        "metadata": meta("AnalysisTemplate", TEMPLATE, NAMESPACE, INSTALLED),
        "spec": {"args": [{"name": "app"}], "metrics": [METRIC]},
    }


def analysis_run(of):
    day = UPDATED[:11]
    return {
        "apiVersion": API,
        "kind": "AnalysisRun",
        "metadata": meta(
            "AnalysisRun",
            RUN,
            NAMESPACE,
            f"{day}{SHARES[0][0]}Z",
            annotations={"rollout.argoproj.io/revision": str(VERSIONS[-1][0])},
            labels={"rollout-type": "Background", HASH: NEW},
            ownerReferences=[owner(of)],
        ),
        "spec": {"args": ARGS, "metrics": [METRIC]},
        "status": {
            "dryRunSummary": {},
            "metricResults": [
                {
                    "count": len(SHARES),
                    "measurements": [{"finishedAt": f"{day}{at}Z", "phase": "Successful", "startedAt": f"{day}{at}Z", "value": f"[{share}]"} for at, share in SHARES],
                    "name": TEMPLATE,
                    "phase": "Running",
                    "successful": len(SHARES),
                }
            ],
            "phase": "Running",
            "runSummary": {"count": 1},
            "startedAt": f"{day}{SHARES[0][0]}Z",
        },
    }


def events(of):
    m = of["metadata"]
    about = {"apiVersion": of["apiVersion"], "kind": of["kind"], "name": m["name"], "namespace": NAMESPACE, "resourceVersion": m["resourceVersion"], "uid": m["uid"]}
    out = []
    for i, (at, reason, message) in enumerate(EVENTS):
        time = f"{UPDATED[:11]}{at}Z"
        out.append(
            {
                "apiVersion": "v1",
                "count": 1,
                "eventTime": None,
                "firstTimestamp": time,
                "involvedObject": about,
                "kind": "Event",
                "lastTimestamp": time,
                "message": message,
                "metadata": {key: value for key, value in meta("Event", f"{NAME}.18ef05d3{i:08x}", NAMESPACE, time).items() if key != "generation"},
                "reason": reason,
                "reportingComponent": "rollouts-controller",
                "reportingInstance": "",
                "source": {"component": "rollouts-controller"},
                "type": "Normal",
            }
        )
    return out


def discovery(data):
    """The kinds of [KINDS] beside those Argo CD serves; the other discovery document tells groups only."""
    group = next(g for g in data["aggregated"]["/apis"]["items"] if g["metadata"]["name"] == GROUP)
    served = next(v for v in group["versions"] if v["version"] == VERSION)
    made = []
    for kind, plural, short, namespaced in KINDS:
        kind_of = {"group": GROUP, "kind": kind, "version": VERSION}
        resource = {
            "resource": plural,
            "responseKind": kind_of,
            "scope": "Namespaced" if namespaced else "Cluster",
            "shortNames": [short],
            "singularResource": kind.lower(),
            "verbs": VERBS,
        }
        if kind == "Rollout":
            scale = {"group": "autoscaling", "kind": "Scale", "version": "v1"}
            resource["subresources"] = [{"responseKind": of, "subresource": name, "verbs": ["get", "patch", "update"]} for name, of in (("scale", scale), ("status", kind_of))]
        made.append(resource)
    plurals = {r["resource"] for r in made}
    served["resources"] = sorted([r for r in served["resources"] if r["resource"] not in plurals] + made, key=lambda r: r["resource"])


def add(data):
    lists, table = data["lists"], data["podTable"]
    nodes = {n["metadata"]["name"]: n for n in lists["v1/nodes"]}
    app = rollout()
    sets = [replica_set(app, version) for version in VERSIONS]
    pods = [pod(of, version, nodes[version[4][1]]) for of, version in zip(sets, VERSIONS)]

    def held(key, made):
        """The objects of [key] with those [made] in place of any of an earlier run, in the order of the API server."""
        others = [o for o in lists.get(key, []) if (o["metadata"].get("namespace"), o["metadata"]["name"].startswith(f"{NAME}-")) != (NAMESPACE, True)]
        lists[key] = sorted(others + made, key=lambda o: (o["metadata"].get("namespace", ""), o["metadata"]["name"]))

    taken = {p["status"].get("podIP") for p in lists["v1/pods"] if not p["metadata"]["name"].startswith(f"{NAME}-")}
    if taken & {p["status"]["podIP"] for p in pods}:
        raise SystemExit(f"another pod holds an address of {NAME}: give it a free one")
    held("apps/v1/replicasets", sets)
    held("v1/pods", pods)
    held("metrics.k8s.io/v1beta1/pods", [usage(p, version, data["capturedAt"]) for p, version in zip(pods, VERSIONS)])
    lists["v1/events"] = [e for e in lists["v1/events"] if e["involvedObject"].get("name") != NAME] + events(app)
    names = {p["metadata"]["name"] for p in pods}
    table["rows"] = sorted([r for r in table["rows"] if r["name"] not in names] + [row(p, data["capturedAt"]) for p in pods], key=lambda r: (r["namespace"], r["name"]))
    data["logs"].update({f"{NAMESPACE}/{p['metadata']['name']}/{NAME}": lines(version) for p, version in zip(pods, VERSIONS)})
    for _, plural, _, _ in KINDS:
        lists[f"{API}/{plural}"] = []
    lists[f"{API}/rollouts"] = [app]
    lists[f"{API}/analysisruns"] = [analysis_run(app)]
    lists[f"{API}/analysistemplates"] = [analysis_template()]
    discovery(data)
    return data
