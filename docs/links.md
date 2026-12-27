# Links

Lookout watches no cluster for you in the background, its home-screen widget
apart, and sends no notification of its own about one. What already notifies you (Alertmanager through ntfy, a
pager, a chat) can carry a link that opens the right page in Lookout.

## The scheme

| Link | Opens |
|---|---|
| `lookout://now` | Now |
| `lookout://alerts` | Alerts |
| `lookout://machines`, `lookout://events` | That tab |
| `lookout://search?q=<search>` | Search on what follows `q=`, written as in its field: `lookout://search?q=ns:media%20is:failing`. A `&` or a `+` of the search itself is written `%26` or `%2B`; a parameter other than `q`, `cluster` and `server` makes it no link. Without `q`, Browse with the keyboard open |
| `lookout://alert/<fingerprint>` | The alert with that Alertmanager fingerprint. When Alertmanager does not list it any more, Alerts, with a line saying so: by the alert's name and with the way to its object when the link has them (`?name=<alertname>&object=<kind>[.<group>]/<namespace>/<name>`) |
| `lookout://object/<kind>[.<group>]/<namespace>/<name>` | The object's page |
| `lookout://object/<kind>[.<group>]/<name>` | The page of a cluster-scoped object (a Node, a Namespace, a ClusterIssuer) |
| `lookout://logs/<namespace>/<pod>` | The logs of a pod, over the pod's page, which the page of its workload replaces once the pod is read |
| `lookout://machine/<node>` | The machine's page: its Node, and what Talos tells of it where a talosconfig is paired and the node runs Talos. `lookout://object/Node/<node>` opens the same page |
| `lookout://kind/<kind>[.<group>]` | Every object of a custom kind, with its health: the list the Instances tab of its CustomResourceDefinition shows. A built-in kind is refused: Browse lists those |
| `lookout://explain/<kind>[.<group>][/<version>]` | The kind's schema, field by field, as `kubectl explain` tells it, built-in kinds too; at the version the cluster prefers when none is written. `?field=<path>` unfolds that field and brings it into view, written as the page copies it (`spec.template.spec.containers[].image`) or as kubectl takes it (`spec.template.spec.containers.image`) |

One optional parameter, `?cluster=<context or server>`, on any link names
the cluster: a kubeconfig context name, or the server address
(`https://10.0.0.1:6443`, with or without `https://`). When it names the
cluster in use, the link opens. When it names another stored cluster, Lookout
asks "Switch to X?" first and reads nothing from that cluster before the
answer. When it names no stored cluster, Now opens with a line saying so.
Without it, the link opens in the cluster in use. Where two stored clusters
have the same context name, `&server=<address>` beside it says which one;
without it, the one in use is taken. A cluster given another address on the
device is known by that one and by its kubeconfig's.

Rules of writing:

- `<kind>` is written as kubectl takes it: the kind as a manifest writes it
  (`Certificate`), its plural, singular or short name, in any case
  (`certificates`, `cert`, `pods`).
- `.<group>` follows the kind for a kind that is not built in, as kubectl
  writes it: `Certificate.cert-manager.io`, `cephclusters.ceph.rook.io`,
  `HelmRelease.helm.toolkit.fluxcd.io`. A kind never holds a dot, so the
  first dot starts the group. Without a group, the cluster's API catalog
  picks the kind the word names: a built-in kind first, else the one in the
  shortest group name. When two groups serve the same kind, write the group.
  Built-in kinds (Pod, Deployment, Node and the like) need none. A Helm
  release, which is no API kind, goes by `Release.helm.sh`, written exactly
  so: `lookout://object/Release.helm.sh/helm-demo/shop`. "Copy link"
  on a page always writes the group of a custom kind.

  ```text
  lookout://object/Certificate.cert-manager.io/media/tls
  lookout://object/cephclusters.ceph.rook.io/rook-ceph/rook-ceph
  lookout://object/deploy/media/jellyfin
  lookout://object/Node/jupiter
  ```
- An object of an integration opens on the integration's screen, as it does
  everywhere in the app: an Argo CD Application on its app page, a
  CephCluster on Ceph, a Ceph pool, filesystem or object store on its page,
  an Alertmanager object on Alerts.
- A name with a character outside letters, digits, `-`, `.`, `_`, `~`, `@`
  and `:` is percent-encoded (`my%20lab`). Kubernetes names need none.
- Every page with a link has it in a copy menu, "Copy link", with the
  cluster in use already in it: next to the name in the header of an
  object's page, of a machine's page (which gives the
  `lookout://machine/<node>` form) and of an alert's page. Copy one to see
  the exact form.
- "Copy summary", in the same menu, copies the link with what the page
  says: the object and its cluster, its state and since when, what is wrong,
  and the `kubectl describe` that shows it on a computer. It is there while
  the page has a state to tell. For an alert: its severity, its state and
  since when, its own words, its runbook, and the `kubectl describe` of the
  object it is about.

## What a link can and cannot do

- A link only navigates. No link restarts, scales, deletes, silences or
  opens a shell, and none ever will: `lookout://` names pages, not actions.
  Any app on the device, and any web page, can send one, so a link is read as
  untrusted text.
- A name in a link names one thing. A link with a name that would be a path
  or a query in a request (`.`, `..`, or one with `/`, `%`, `?`, `#` or `\`
  once decoded) is not read.
- A link Lookout does not read (another page name, a missing or empty name)
  opens Now with one line that shows it.
- With the app lock on, the lock asks first. The link waits and opens after
  the unlock.
- Back from a linked page goes to the tab the page belongs to (Now for
  alerts and integration screens, Machines for a machine or a Node, Browse
  for any other object and for logs, from the page of the pod or its workload), whatever was in front when the link
  came: Settings or any other page opened over the tabs closes first. From
  that tab Back does what it does from any tab: to Now, then out of the app.
- Only the `lookout://` scheme: Lookout takes no `https://` links. An
  `https://` link opens an app without asking only when the app's developer
  proves they own the domain, and Lookout has no domain to verify.

## The app's icon

A long press on Lookout's icon offers Search (ready to type), Machines and
Events; a tap opens Now. They are the links above, for the cluster in use, and
the app lock asks first. They name nothing of a cluster: the launcher shows
them while the app is locked.

## Trying a link

From a computer, with a device or an emulator attached:

```bash
adb shell am start -a android.intent.action.VIEW -d 'lookout://alerts'
adb shell am start -a android.intent.action.VIEW \
  -d 'lookout://object/Pod/media/jellyfin-0?cluster=lab'
```

From ntfy, by hand (`Click` is what a tap on the notification opens, a
`view` action adds a button):

```bash
curl \
  -H "Title: jellyfin-0 is crash looping" \
  -H "Click: lookout://object/Pod/media/jellyfin-0?cluster=lab" \
  -H "Actions: view, Logs, lookout://logs/media/jellyfin-0?cluster=lab" \
  -d "CrashLoopBackOff, 12 restarts" \
  https://ntfy.example.com/alerts
```

## From Alertmanager to ntfy

The link has to be built from the alert (its fingerprint, its `namespace`
and `pod` labels), so whatever builds the ntfy message must template the
click address. ntfy's own message templates (`?template=alertmanager`,
inline or from a file) fill the title, the message and the priority only,
not `click` nor `actions`. The two ways below do.

The fingerprint a notification template gives (`.Fingerprint` of an alert)
is the one Lookout reads from the Alertmanager API, so
`lookout://alert/{{ .Fingerprint }}` names the same alert. A notification
that groups several alerts has several fingerprints: link one alert per
notification (`group_by: ['...']`), or link `lookout://alerts`.

The examples below follow the documentation of ntfy and Alertmanager. They
were not run against a live Alertmanager here: send a test alert and tap the
notification before relying on them.

### Alertmanager alone (0.32 or newer)

Since 0.32 a webhook receiver can template its whole payload. This one
posts ntfy's JSON message format to the root address of the ntfy server:

```yaml
route:
  receiver: ntfy
  group_by: ['...']   # one alert per notification, so the link names one alert

receivers:
  - name: ntfy
    webhook_configs:
      - url: https://ntfy.example.com/
        http_config:
          authorization:
            credentials_file: /etc/alertmanager/ntfy-token
        payload:
          topic: alerts
          title: '{{ .CommonLabels.alertname }}'
          message: '{{ .CommonAnnotations.summary | toJson }}'
          click: 'lookout://alert/{{ (index .Alerts 0).Fingerprint }}?cluster=lab&name={{ .CommonLabels.alertname | urlquery }}&object=pod/{{ .CommonLabels.namespace }}/{{ .CommonLabels.pod }}'
```

`name` and `object` are optional, and only read once the alert is over: a
tap on a notification of this morning then says which alert it was and
leads to its pod. An alert without a pod leaves `object` with an empty
name, which is ignored; so is a `name` that does not read. `urlquery`
encodes the name of an alert that has a space, a `&` or a `%`.

Replace `lab` by the context name the cluster has in Lookout. For alerts
that name a pod, link the pod or its logs instead:

```yaml
          click: 'lookout://logs/{{ .CommonLabels.namespace }}/{{ .CommonLabels.pod }}?cluster=lab'
```

An alert without those labels gives a link with an empty name, which
Lookout refuses and shows on Now.

### Any Alertmanager, with a bridge

[alertmanager-ntfy](https://github.com/alexbakker/alertmanager-ntfy) sends
one ntfy message per alert and templates any ntfy header from the alert:

```yaml
ntfy:
  notification:
    topic: alerts
    templates:
      title: '{{ index .Annotations "summary" }}'
      headers:
        X-Click: 'lookout://alert/{{ .Fingerprint }}?cluster=lab&name={{ index .Labels "alertname" | urlquery }}&object=pod/{{ index .Labels "namespace" }}/{{ index .Labels "pod" }}'
        X-Actions: 'view, Logs, lookout://logs/{{ index .Labels "namespace" }}/{{ index .Labels "pod" }}?cluster=lab'
```

Point a plain `webhook_configs` receiver of Alertmanager at the bridge.
