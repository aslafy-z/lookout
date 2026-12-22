"""The devices of the in-app demo, written by hand: the machines of lookout-demo have none.

Everything here is made up, on the shape the scheduler and a driver give the objects of Dynamic
Resource Allocation (resource.k8s.io/v1), which every cluster of the demo's version serves.
`worker-1` offers two GPUs and Jellyfin holds one of them, through a claim its Deployment makes
for each pod from a template; `worker-3` offers one that its driver tainted, which no pod gets.

capture.py calls [add] on what it captured, the same at every run.
"""
import uuid

API = "resource.k8s.io/v1"
DRIVER = "gpu.example.com"
CREATED = "2026-12-07T16:30:44Z"
APP, NAMESPACE, NODE = "jellyfin", "media", "worker-1"
TEMPLATE = "transcoder"
CLAIM = "gpu"
REQUESTS = {"devices": {"requests": [{"name": CLAIM, "exactly": {"allocationMode": "ExactCount", "count": 1, "deviceClassName": DRIVER}}]}}


def meta(kind, name, namespace=None, **more):
    uid = str(uuid.uuid5(uuid.NAMESPACE_DNS, f"{kind}.{namespace or ''}.{name}.demo"))
    held = {"name": name, "uid": uid, "creationTimestamp": CREATED, "resourceVersion": str(3000 + int(uid[:4], 16) % 900)}
    return {**held, **({"namespace": namespace} if namespace else {}), **more}


def slice_of(node, devices):
    """The slice of [node]: its [devices], each a name and what taints it."""
    name = node["metadata"]["name"]
    return {
        "apiVersion": API,
        "kind": "ResourceSlice",
        "metadata": meta("ResourceSlice", f"{name}-{DRIVER}-x7k2p", ownerReferences=[{"apiVersion": "v1", "controller": True, "kind": "Node", "name": name, "uid": node["metadata"]["uid"]}]),
        "spec": {
            "driver": DRIVER,
            "nodeName": name,
            "pool": {"generation": 1, "name": name, "resourceSliceCount": 1},
            "devices": [
                {
                    "name": device,
                    "attributes": {"model": {"string": "Example T4"}, "driverVersion": {"version": "1.4.0"}, "index": {"int": i}},
                    "capacity": {"memory": {"value": "16Gi"}},
                    **({"taints": [{"key": taint, "effect": "NoSchedule", "timeAdded": CREATED}]} if taint else {}),
                }
                for i, (device, taint) in enumerate(devices)
            ],
        },
    }


def claims(spec):
    """The pod spec of Jellyfin with its claim, which its container uses."""
    spec["resourceClaims"] = [{"name": CLAIM, "resourceClaimTemplateName": TEMPLATE}]
    for container in spec["containers"]:
        container.setdefault("resources", {})["claims"] = [{"name": CLAIM}]


def add(data):
    lists = data["lists"]

    def one(key, start):
        return next(o for o in lists[key] if o["metadata"].get("namespace") == NAMESPACE and o["metadata"]["name"].startswith(start))

    nodes = {n["metadata"]["name"]: n for n in lists["v1/nodes"]}
    pod = one("v1/pods", f"{APP}-")
    if pod["spec"]["nodeName"] != NODE:
        raise SystemExit(f"{APP} runs on {pod['spec']['nodeName']}: its GPU is on {NODE}")
    for spec in (one("apps/v1/deployments", APP)["spec"]["template"]["spec"], one("apps/v1/replicasets", f"{APP}-")["spec"]["template"]["spec"], pod["spec"]):
        claims(spec)
    name = pod["metadata"]["name"]
    claim = f"{name}-{CLAIM}-8h4wz"
    pod["status"]["resourceClaimStatuses"] = [{"name": CLAIM, "resourceClaimName": claim}]
    lists[f"{API}/deviceclasses"] = [
        {"apiVersion": API, "kind": "DeviceClass", "metadata": meta("DeviceClass", DRIVER), "spec": {"selectors": [{"cel": {"expression": f"device.driver == '{DRIVER}'"}}]}}
    ]
    lists[f"{API}/resourceclaimtemplates"] = [
        {"apiVersion": API, "kind": "ResourceClaimTemplate", "metadata": meta("ResourceClaimTemplate", TEMPLATE, NAMESPACE), "spec": {"spec": REQUESTS}}
    ]
    lists[f"{API}/resourceclaims"] = [
        {
            "apiVersion": API,
            "kind": "ResourceClaim",
            "metadata": meta(
                "ResourceClaim",
                claim,
                NAMESPACE,
                annotations={"resource.kubernetes.io/pod-claim-name": CLAIM},
                finalizers=["resource.kubernetes.io/delete-protection"],
                ownerReferences=[{"apiVersion": "v1", "blockOwnerDeletion": True, "controller": True, "kind": "Pod", "name": name, "uid": pod["metadata"]["uid"]}],
            ),
            "spec": REQUESTS,
            "status": {
                "allocation": {
                    "allocationTimestamp": CREATED,
                    "devices": {"results": [{"device": "gpu-0", "driver": DRIVER, "pool": NODE, "request": CLAIM}]},
                    "nodeSelector": {"nodeSelectorTerms": [{"matchFields": [{"key": "metadata.name", "operator": "In", "values": [NODE]}]}]},
                },
                "reservedFor": [{"name": name, "resource": "pods", "uid": pod["metadata"]["uid"]}],
            },
        }
    ]
    lists[f"{API}/resourceslices"] = [slice_of(nodes[NODE], [("gpu-0", None), ("gpu-1", None)]), slice_of(nodes["worker-3"], [("gpu-0", "ecc-errors")])]
    return data
