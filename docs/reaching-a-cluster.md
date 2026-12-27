# Reaching a cluster from a device

Lookout talks to the cluster from the device itself: HTTPS to the `server:` of
the kubeconfig, and gRPC to the Talos API (port 50000) when a talosconfig is
paired. It carries no VPN and no tunnel of its own, so the device's network
has to reach those addresses, or the proxy the kubeconfig names in
`proxy-url`. Integrations (metrics, logs, alerts, Argo CD)
are read through the API server, so they need no path of their own.

This page covers how to give the device that path, which identity to hand it,
and how to move the config onto it.

## What Lookout reads in a kubeconfig

| Field | Lookout |
|---|---|
| `server` | Used as written, with `https://` before an address that has no scheme. The device must resolve and reach it; another address can be given in its place, see [An address that is the computer's own](#an-address-that-is-the-computers-own). `http://` is refused, but to the device itself (`localhost`, `127.0.0.1`): the credentials would go in clear |
| `certificate-authority-data` | Used. Without it, the CAs of Android are trusted |
| `insecure-skip-tls-verify` | Used |
| `tls-server-name` | Used: the name asked of the server (SNI) and checked in its certificate, in place of the host of `server:` |
| `proxy-url` | Used: `http://`, `https://` and `socks5://`, with a user and a password in the URL, see [A proxy](#3-a-proxy-or-a-bastion) |
| `client-certificate-data` with `client-key-data` | Used |
| `token` | Used. As for kubectl, an `exec` beside a token or an embedded certificate is not run |
| `exec` running kubelogin (`kubectl oidc-login`) | Lookout signs in at the issuer itself, see [OIDC sign-in](features/settings.md#oidc-sign-in) |
| `namespace` of the context | Used for credentials bound to a namespace |
| `exec` of a cloud: `aws eks get-token`, `aws-iam-authenticator`, `gke-gcloud-auth-plugin`, Azure's `kubelogin`, `doctl`, `rancher token` | Lookout asks once for credentials of that cloud and makes the token itself, see [Clouds](#clouds) |
| Any other `exec` | Refused, the cluster says why: a device cannot run the program. For a program not named kubelogin, it links to [An identity for the device](#an-identity-for-the-device) |
| `auth-provider` | `gcp` is read as `gke-gcloud-auth-plugin`. `oidc` is refused with the way out, the kubelogin `exec` plugin; `azure` too, with `kubelogin convert-kubeconfig`; any other is refused |
| `certificate-authority`, `client-certificate`, `client-key` (paths) | Refused: the files are not on the device. Embed them with `kubectl config view --flatten` (it stops at a file that is missing; `--minify --context <name>` before it leaves the other contexts out), or scan the codes of `scripts/lookout-qr.sh`, which flattens |
| `tokenFile` | Refused: the file is not on the device, and flattening does not copy it. Put the token under `token` |
| `username` and `password` | Refused: Kubernetes no longer takes them |
| `DATA+OMITTED`, `REDACTED` | Refused: `kubectl config view` without `--flatten` or `--raw` left the data out |
| `*-data` that is not base64 of PEM | Refused, the context says which: not base64, PEM text not encoded, or base64 of something else (often encoded twice) |
| `as`, `as-groups`, `as-uid`, `as-user-extra` (impersonation) | Used: every call to the API server acts as them, as `kubectl --as` does. They are the cluster's Act as setting until it is changed on the cluster's page, see [Acting as another user](#acting-as-another-user) |

Lookout checks the API server's certificate against the host in `server:`,
so the certificate must name the address the device uses (a SAN). When it
does not, `tls-server-name` gives a name the certificate does carry
(kubeadm puts `kubernetes` in it): the connection still goes
to `server:`, the name is sent as SNI and the certificate is checked against
it. An IP address there is checked and not sent. With
`insecure-skip-tls-verify` the name is still sent and nothing is checked.
The cluster's page shows the name under Connection.

### An address that is the computer's own

k3s, kind, k3d, minikube and Docker Desktop write a kubeconfig for the
computer they run on: `https://127.0.0.1:6443`, `https://0.0.0.0:6550`,
`https://kubernetes.docker.internal:6443`. On a device that address is the
device itself, which the import says in amber. Give the address of the
computer in the pencil of the cluster's row, or later with **Change
address** on the cluster's page: `192.168.1.20:6443`, or its name on a
VPN. The kubeconfig is kept as it is.

The certificate may then name the address given or the host of the
kubeconfig, so the one k3s or kind made for `127.0.0.1` is still checked
against the cluster's CA. At an IP address, the kubeconfig's host is asked
for (SNI) when it is a name; a `tls-server-name` stays the one name asked
for and checked.

The API server must also listen beyond the computer: k3s does; kind and
k3d publish the port on the address set at creation (`apiServerAddress` in
kind's config, `--api-port 0.0.0.0:6550` for k3d).

### Acting as another user

A cluster can act as another user, with its groups, as `kubectl --as` and
`--as-group` do: the credentials of the kubeconfig authenticate, and the API
server authorizes every call as the user acted as. It comes from the `as`
fields of the kubeconfig user, or from **Act as** on the cluster's page
(user and groups; UID and extra fields under Details), which the device
keeps without changing the kubeconfig. Every call to the API server carries
the `Impersonate-User`, `Impersonate-Group` (one per group), `Impersonate-Uid`
and `Impersonate-Extra-<key>` headers: reads, writes and their dry runs,
logs, shells, port-forwards and the access reviews that tell what may be
read, so the cluster's Access section is the user's. Nothing else gets them:
not the Talos API, not a cloud. The
credentials need the `impersonate` verb on that user and those groups:

```yaml
apiVersion: rbac.authorization.k8s.io/v1
kind: ClusterRole
metadata:
  name: lookout-act-as-alice
rules:
- apiGroups: [""]
  resources: ["users"]
  verbs: ["impersonate"]
  resourceNames: ["alice"]
- apiGroups: [""]
  resources: ["groups"]
  verbs: ["impersonate"]
  resourceNames: ["developers"]
```

Without it the API server refuses every call, and the cluster says it once,
as it says refused credentials: "Act as refused", with what to allow ("bob
may not act as alice on this cluster: its role needs the verb impersonate on
users "alice"."). Groups, a UID or extra fields without a user cannot be
saved: the API server refuses them. Neither can a value with a character a
request header cannot carry (anything but printable ASCII); one that comes
from the kubeconfig fails every call of the cluster with that sentence, under
"Act as cannot be used" and a button to the cluster's page, until Act as is
changed: nothing is sent. Extra keys are kept in lowercase, as the API server reads
them.

Changing Act as asks for no unlock: the cluster's RBAC decides what the
user may do, and every write still passes the read-only switch, its dry run
and the device unlock. The change closes the cluster's open shells and
port-forwards, which were opened as the identity before, forgets what was
read as it (as Clear cache does), and every screen reads anew. No call to
the API server follows a redirect, so the headers never reach another host
or another path that way.

What is refused is said where the context shows, in the import sheet, the
context switcher and the cluster's page: the field, its line in the file,
and the fix in a sentence. A context that cannot be used never keeps the
others of the file out. A file that is not valid YAML is refused with the
line and column, and the parser's own words under Details. A
`current-context` that names no context of the file is pointed out and
ignored.

## Ways in, best first

For a homelab: a mesh VPN, or the Tailscale operator's proxy when the cluster
already runs Tailscale. For work: the VPN or mesh the company already has,
with OIDC sign-in when the cluster uses kubelogin; else the Tailscale
operator's proxy. A public API server comes last in both cases.

### 1. A mesh VPN to the API endpoint

Tailscale or Headscale, plain WireGuard, NetBird: the device joins the private
network and reaches the API server at a private address. Nothing listens on
the internet, and the kubeconfig that works on a laptop inside that network
works on the device.

The simplest form routes the cluster's own subnet, so the device uses the same
address as a machine at home and the certificate already names it. With
Tailscale, on a Linux machine of that network (with IP forwarding on), then
approve the route in the admin console; Android takes approved routes without
a setting:

```bash
sudo tailscale set --advertise-routes=192.168.1.0/24
```

`server:` stays what it is (`https://192.168.1.10:6443`). With WireGuard on
the router, put the cluster's subnet in the `AllowedIPs` of the device's
tunnel.

When the VPN runs on the control plane itself and the device uses the VPN's
address or name (`https://cp1.tailnet-name.ts.net:6443`), that address is new
to the certificate: add it to the API server's SANs, then set it in
`server:`. On Talos see below; kubeadm has `apiServer.certSANs` in its
`ClusterConfiguration`, k3s has `--tls-san`.

### 2. The Tailscale Kubernetes operator's API server proxy

The operator can publish the API server on the tailnet under its own name,
with a publicly trusted certificate for that name (HTTPS must be on for the
tailnet). The SAN question goes away: `server:` is the proxy's full name,
without `certificate-authority-data`. The device runs the Tailscale app, and
the tailnet policy must let it reach the proxy on TCP 443.

In **auth mode** (`apiServerProxyConfig.mode="true"` in the Helm chart) the
proxy impersonates the tailnet identity of the device: the device's Tailscale
user is the Kubernetes user, and the kubeconfig holds no secret. Give that
user rights:

```bash
kubectl create clusterrolebinding tailnet-view \
  --user="alice@example.com" --clusterrole=view
```

`tailscale configure kubeconfig <proxy name>` writes the entry on a computer.
For the device, the same as a file:

```yaml
apiVersion: v1
kind: Config
clusters:
  - name: lab
    cluster:
      server: https://tailscale-operator.tailnet-name.ts.net
users:
  - name: tailscale-auth
    user:
      token: unused
contexts:
  - name: lab
    context:
      cluster: lab
      user: tailscale-auth
current-context: lab
```

In **noauth mode** (`apiServerProxyConfig.mode="noauth"`) the proxy only
carries the request, and the API server authenticates it. Use a kubeconfig
with a `token` (the ServiceAccount recipe below) and the proxy's name as
`server:`. A client certificate does not work here: the proxy does not pass
it on. This is the mode for EKS, GKE and AKS, whose own kubeconfigs need a
program the device cannot run.

### 3. A proxy, or a bastion

A cluster behind an HTTP or SOCKS5 proxy the device can reach is reached with
the `proxy-url` of its cluster entry, as with kubectl:

```yaml
clusters:
- name: lab
  cluster:
    server: https://10.0.0.1:6443
    certificate-authority-data: ...
    proxy-url: socks5://user:password@bastion.example.com:1080
```

| `proxy-url` | Lookout |
|---|---|
| `http://host:port` | An HTTP `CONNECT` tunnel to the API server. A user and a password go as HTTP Basic, with the request |
| `https://host:port` | The same, over TLS to the proxy. Its certificate must name the proxy's host and come from a CA of Android or from the cluster's `certificate-authority-data` (which may hold several certificates) |
| `socks5://host:port` | SOCKS5. A user and a password are sent as SOCKS5 asks for them (RFC 1929). `socks5h://` means the same |

Without a port: 80, 443 and 1080. Characters such as `@` or `:` in the user
or the password are percent-encoded (`%40`, `%3A`). Any other scheme, or a
URL without a host, is refused and the cluster says why.

What goes through it: every connection Lookout opens to that API server,
so lists, watches, logs, shells, port-forwards and the integrations read
through the API server. The proxy resolves the name in `server:`, the device
does not, so a name only the far network knows works. A port-forward still
listens on the device's `127.0.0.1`. `tls-server-name` and the CA apply to
the API server behind the proxy as they do without one. With
`insecure-skip-tls-verify` the certificate of an `https://` proxy is not
checked either. The client certificate of the user is never shown to the
proxy.

What does not go through it: the Talos API (a talosconfig has no such
field, see [Talos](#talos)) and the OIDC issuer of a kubelogin user, which
the device reaches by itself, as kubelogin does. The proxy Android has for
the network is not used for a cluster that has a `proxy-url`.

The password is a credential. It lives in the kubeconfig, which is stored
encrypted, and the cluster's page shows the proxy with the password masked
(`socks5://user:•••@bastion.example.com:1080`). An `http://` or `socks5://`
proxy receives it in clear, as it does from kubectl: use those over a
network you trust, or an `https://` proxy.

Lookout opens no SSH tunnel. A bastion that only speaks SSH is used from a
machine that runs `ssh -D` and publishes that SOCKS5 port to the device, or
replaced by a VPN app on the device that ends inside that network.

### 4. A public API server

It works, and it costs the most. A firewall rule by source address does not
hold for a device, whose address changes with every network, so the endpoint
ends up open to everyone: any flaw in the API server and any leaked
credential is then reachable from anywhere, and the server answers a few
paths (`/version`, `/healthz`) to anyone. The certificate must carry the
public name as a SAN, and every kubeconfig must be changed to it.

If nothing else is possible: a named, short-lived identity (OIDC, or the
token below with a short `--duration`), never the admin client certificate,
and the cluster set read-only in Lookout. Never publish the Talos API.

## Talos

The Talos pages need the Talos API (apid, TCP 50000) of one control plane
machine, over the same path as the Kubernetes API. Lookout connects to the
first `endpoints:` entry of the talosconfig and asks that machine to forward
calls to the others, as `talosctl -n` does, so the workers need no path from
the device. When it cannot connect to that entry it goes on through the next
one, and stays there while it answers: list every control plane machine the
device can reach. A call that was sent is never sent again through another
machine. A talosconfig without endpoints falls back to the host of the
kubeconfig's `server:`; list a control plane machine's own address instead
when that host is a shared virtual IP or a load balancer.

`tls-server-name` and `proxy-url` are fields of the kubeconfig and stop at
the Kubernetes API: the Talos API is dialled directly, and its certificate
is checked against the endpoint. That holds for the fallback too, which
takes the host of `server:` and nothing else. A cluster reached through a
proxy therefore shows its Talos pages only when the device also has a direct
path to apid.

KubeSpan does not help: it is a WireGuard mesh between the machines of the
cluster, and a device cannot join it.

The certificate apid serves must name each endpoint the device uses, as for
the API server. Talos adds the machine's interface addresses by itself; any
other address or name (a VPN name, a public name) goes in the machine
configuration of the control plane machines:

```yaml
machine:
  certSANs:
    - cp1.tailnet-name.ts.net
```

That covers the Talos API. The Kubernetes API server's certificate has its
own list. From Talos 1.14 it is in the `KubeAPIServerConfig` document:

```yaml
apiVersion: v1alpha1
kind: KubeAPIServerConfig
certExtraSANs:
  - cp1.tailnet-name.ts.net
```

Up to Talos 1.13, and in a configuration that still has `cluster.apiServer`,
it is `cluster.apiServer.certSANs`. A configuration takes one form or the
other, not both.

A talosconfig is `os:admin` unless made otherwise. For a device that only
reads, issue one with the reader role and a shorter life:

```bash
talosctl config new --roles os:reader --crt-ttl 720h lookout-talosconfig
```

Reading a file and the debug shell take `os:admin`, and the other Talos
actions `os:admin` or `os:operator`; Lookout says so when the role refuses a
call. With `os:admin`, Lookout can show, download and share any file of a
machine, keys and the machine configuration included, each behind the
unlock of the device, every time; with the reader role it lists them and
reads none.

The key of a talosconfig is of the type of the cluster's Talos authority:
Ed25519 for a cluster made with Talos 1.14 or older, EC from 1.15. Lookout
signs in with both. It does not with the post-quantum key (ML-DSA) of
`talosctl gen config --with-pqc` or `talosctl rotate-ca --with-pqc`, and
says so.

## Clouds

EKS, GKE, AKS, DigitalOcean and Rancher write kubeconfigs that run a
program of theirs to get a token. A device cannot run it, so Lookout does
what the program does, with credentials given once on the device and kept
there encrypted (see [Cloud sign-in](features/settings.md#cloud-sign-in)):

| Cloud | Give the device | Notes |
|---|---|---|
| EKS | An access key, or IAM Identity Center (start URL, region, account, role), or the laptop's `~/.aws/config` | The key's user or role needs an access entry or an `aws-auth` mapping, as on the laptop. A role in `--role-arn` is assumed with the key or with the IAM Identity Center role. The profile of `--profile` or `AWS_PROFILE` is read from an imported `~/.aws/config`, see [AWS profiles](#aws-profiles) |
| GKE | The ID and secret of an OAuth client of the Desktop type in a project of yours | Google takes a loopback redirect from a Desktop client only, and Lookout ships no client of its own. The account signs in in the browser, as with `gcloud auth login` |
| AKS | An Entra ID account (a code to approve, as `--login devicecode`), or a service principal's secret | Each `--login` mode is in [Azure's kubelogin](#azures-kubelogin) below. Local accounts (`az aks get-credentials --admin`) hold a certificate and need none of this |
| DigitalOcean | An API token that can read Kubernetes | DigitalOcean gives the cluster's own token for it, valid for days |
| Rancher | An API key | Through Rancher's address, `https://<rancher>/k8s/clusters/<id>`, or straight to the cluster, see [Rancher's authorized cluster endpoint](#ranchers-authorized-cluster-endpoint). A kubeconfig Rancher generated with its token (the default) needs nothing |

The cloud still decides who gets in: these are the credentials of a person
or a robot, and the cluster's RBAC applies to them. For a device that may be
lost, [An identity for the device](#an-identity-for-the-device) is the
narrower choice.

### AWS profiles

A kubeconfig of `aws eks update-kubeconfig` or eksctl often names an AWS
profile, with `--profile` or `AWS_PROFILE`, whose settings live in
`~/.aws/config` on the laptop. Bring that file to the device the way a
kubeconfig comes (the QR script's **AWS config** entry or `-w`, a file,
the clipboard, a share) and the sign-in sheet of the cluster starts from
the profile. The sheet of a cluster whose profile was not imported has
**File**, **Paste** and **Scan** for it; a scan closes the sheet and opens
it again once the file is added.

| The profile | On the device |
|---|---|
| `sso_session` and its `[sso-session name]` block, or the legacy `sso_start_url`, `sso_region`, `sso_account_id`, `sso_role_name` | IAM Identity Center filled in: **Get a code** goes straight to the code to approve |
| `role_arn` with a `source_profile` that uses IAM Identity Center | The same, then the role assumed with the credentials of the permission set |
| `role_arn` with a `source_profile` that has an access key | The key, then the role assumed with it, when the credentials file was imported too |
| An access key in `~/.aws/credentials` (or in the config file) | **Check and keep** with that key, when the credentials file was imported; else the form, its role filled in, and a way to import it |
| `credential_process`, `credential_source`, `web_identity_token_file` | Said in the sheet: a program, the machine's own identity or a token file on the laptop cannot come to a device. Enter a key or IAM Identity Center values instead |
| `external_id` of a role | Sent when the role is assumed |
| `mfa_serial` of a role assumed with an access key | The sheet asks for the code, which opens a session of 12 hours: the role is assumed again over them without asking, then the cluster asks to sign in again. The cluster keeps the session, not the key, which stays with the imported credentials file. The other clusters whose profile has the same key and the same MFA device are offered that session, without a code, and each keeps it until it signs out. A role that limits the age of the MFA is refused before the 12 hours: sign in again with a new code |
| `mfa_serial` with a `source_profile` that uses IAM Identity Center, a role assumed through another role, a role in both the profile and `--role-arn` | Said in the sheet: Lookout assumes one role, and AWS takes a code with an access key only |

The region of the kubeconfig wins over the profile's `region`. With no
profile named, the `default` profile is used when it was imported.
**Enter other credentials** in the sheet leaves the profile for the form.

Only the settings above are kept, encrypted like the kubeconfigs; the
rest of the file (`output`, `s3`, `services`) is left out. Access keys come
only with the credentials file, which goes when it is asked for: the QR
script's **AWS config and access keys** entry or `-W`, or the file itself
shared or picked. The script's **AWS config** entry leaves out the keys a
config file may hold; a config file brought another way keeps them, and
the import sheet says how many profiles hold one before **Add**. A file
imported alone replaces only what came from that file, its keys included. Settings, **AWS
profiles**, **Remove** deletes them from the device; the credentials of a
cluster already signed in stay until its own **Sign out**. The device never
sees `~/.aws/sso/cache`: each cluster signs in to IAM Identity Center on
its own.

### Azure's kubelogin

`kubelogin get-token` signs in one of several ways, chosen by `--login`
(`kubelogin convert-kubeconfig -l <mode>` writes it). Lookout runs two of
them itself, the device code and a service principal's secret, and offers
those for the others. The sign-in sheet says which way the kubeconfig takes
and what Lookout does instead:

| `--login` | Lookout | The sheet says |
|---|---|---|
| `devicecode` (the default) | Runs it: a code to approve in a browser, with the kubeconfig's `--client-id` and `--tenant-id` | Nothing more |
| `interactive` | The device code, for the same account | That the browser sign-in becomes a code |
| `ropc` | The device code, for the same account. Lookout never asks for a password | That the password sign-in becomes a code |
| `azurecli`, `azd` | The device code, for the same account, with kubelogin's own client | That the token of `az login` or `azd auth login` is not on the device |
| `spn` with a secret | Runs it: the client ID from the kubeconfig, the secret typed once | Nothing more |
| `spn` with `--client-certificate` | Cannot: the certificate file is on the computer | Add a client secret to the service principal, sign in as a person, or give the device its own identity, with the link |
| `msi` | Cannot: the managed identity belongs to an Azure machine | Sign in as a person or a service principal, or give the device its own identity, with the link |
| `workloadidentity` | Cannot: the federated token belongs to a pod | The same, with the application's client ID filled in for a secret of its own |
| `azurepipelines` | Cannot: the service connection belongs to a pipeline job | The same as `msi` |
| Any other | Offers both ways | That Lookout does not know the mode, then the same as `msi` |

A person who signs in this way gets the rights of that person, not those of
the machine, pod or pipeline. A kubeconfig without `--server-id` is refused
with the fix: write it again with `az aks get-credentials`, then
`kubelogin convert-kubeconfig -l devicecode`.

### Rancher's authorized cluster endpoint

A kubeconfig Rancher generates has a context through Rancher, named after
the cluster, whose `server:` is `https://<rancher>/k8s/clusters/<id>`.
When the cluster's authorized cluster endpoint (ACE) is on (RKE2 and K3s
clusters), it also has contexts straight to the cluster's API server: one
per control plane node (`<cluster>-<node>`, at the node's address) or one
for the endpoint's FQDN (`<cluster>-fqdn`). They carry the cluster's own CA
and the same user as the context through Rancher; the cluster checks the
token with Rancher's `kube-api-auth` service on it.

| Context | The import sheet says | Lookout |
|---|---|---|
| Through Rancher | Through Rancher at `<rancher>` | Sends the token to Rancher, which passes the request on. Works wherever Rancher answers |
| Straight to the cluster | Straight to the cluster, past Rancher (authorized cluster endpoint) | Sends the same token to the cluster's address, checked against the CA Rancher wrote. Works when Rancher is down, if the device reaches that address |

When a file has both, the sheet says so above the contexts, and each
context is added as its own cluster, so both can be kept and picked from
the switcher by name. A certificate the CA does not cover, or that does not
name the address, fails with a sentence naming the authorized cluster
endpoint and the way round it: the context through Rancher, or a kubeconfig
downloaded again once the endpoint's CA is set in Rancher (an FQDN behind a
load balancer serves the balancer's certificate).

With `rancher token` (`kubeconfig-generate-token` off), Lookout asks for an
API key. A context straight to the cluster takes only a key scoped to that
cluster (Account & API Keys, Scope), and the sheet says so. Rancher refuses
a scoped key on its own API, so Lookout checks such a key on the cluster's
address through Rancher and does not learn whose it is. Each context of the
file asks for its key once.

<a id="an-identity-for-the-phone"></a><!-- the anchor earlier releases of the app link to -->

## An identity for the device

A device gets lost. Give it its own identity, with the least it needs, that
can be revoked without touching anyone else's access. A ServiceAccount does
that on any cluster, EKS, GKE and AKS included, where it stands in for the
provider's exec plugin and its credentials.

Create the account and let it read:

```bash
kubectl -n kube-system create serviceaccount lookout
kubectl create clusterrolebinding lookout-view \
  --clusterrole=view --serviceaccount=kube-system:lookout
```

`view` reads most namespaced objects and no Secret. It leaves out what has no
namespace and the service proxy, so add them for Machines, storage and the
integrations (drop `services/proxy` to keep the device away from the
Services, at the cost of metrics, stored logs and alerts):

```bash
kubectl create clusterrole lookout-extra --verb=get,list,watch \
  --resource=nodes,persistentvolumes,storageclasses.storage.k8s.io,services/proxy
kubectl create clusterrolebinding lookout-extra \
  --clusterrole=lookout-extra \
  --serviceaccount=kube-system:lookout
```

Custom resources (Argo CD, Flux, cert-manager, CloudNativePG) show when
their project adds its kinds to `view`; when it does not, add a rule for
them.

Then build the kubeconfig, from a shell whose current context is the
cluster. Set `SERVER` to the address the device will use when it differs:

```bash
SERVER=$(kubectl config view --minify -o jsonpath='{.clusters[0].cluster.server}')
kubectl config view --minify --raw \
  -o jsonpath='{.clusters[0].cluster.certificate-authority-data}' \
  | base64 -d > ca.crt
TOKEN=$(kubectl -n kube-system create token lookout --duration=720h)

kubectl --kubeconfig lookout.yaml config set-cluster lab \
  --server="$SERVER" --certificate-authority=ca.crt --embed-certs=true
kubectl --kubeconfig lookout.yaml config set-credentials lookout \
  --token="$TOKEN"
kubectl --kubeconfig lookout.yaml config set-context lab \
  --cluster=lab --user=lookout
kubectl --kubeconfig lookout.yaml config use-context lab
```

Check it before it leaves the computer:

```bash
kubectl --kubeconfig lookout.yaml get pods -A
kubectl --kubeconfig lookout.yaml auth can-i delete pods -A   # no
kubectl --kubeconfig lookout.yaml auth can-i list secrets -A  # no
```

The token ends after the duration asked, and the API server may shorten it
(managed clusters often do). Lookout reads its end from the file, shows it on
the page of the cluster, and lists it on Now for the last quarter of its life
(a week for this one). Once it is over, reads fail, the API server answering 401:
run `create token` again and import the new file, which replaces the old
one. Deleting the ServiceAccount revokes every token made for it at once.

A token that does not expire is possible, for a cluster whose limit is too
short to live with. It is a standing secret: prefer the one above.

```bash
kubectl apply -f - <<'EOF'
apiVersion: v1
kind: Secret
metadata:
  name: lookout-token
  namespace: kube-system
  annotations:
    kubernetes.io/service-account.name: lookout
type: kubernetes.io/service-account-token
EOF
TOKEN=$(kubectl -n kube-system get secret lookout-token \
  -o jsonpath='{.data.token}' | base64 -d)
```

Deleting that Secret revokes it.

### Writes

To restart, scale, edit, open a shell or forward a port, add `edit` in the
namespaces where the device may act, not across the cluster:

```bash
kubectl -n media create rolebinding lookout-edit \
  --clusterrole=edit --serviceaccount=kube-system:lookout
```

`edit` also reads the Secrets of that namespace. Cordon, uncordon and drain
need `patch` on `nodes` on top. A shell on a node creates a privileged pod:
an identity that may do it owns the cluster. Writes on custom resources
follow the rights their project gives.

Whatever the identity may do, a cluster can be set read-only on the device
(Settings, the cluster's page, **Safety**): Lookout then refuses every write,
every shell and every port-forward before anything is sent. It guards
against a slip of the thumb. It does not replace a narrow identity, which
holds when the device or the file is in other hands.

### When the device is lost or replaced

What Lookout holds is encrypted with a key that stays in the device, and
the app lock (Settings) asks who opens it. Neither replaces ending the
access. What ends it depends on what the device held:

| On the device | What ends its access |
|---|---|
| The ServiceAccount above | `kubectl -n kube-system delete serviceaccount lookout` |
| A client certificate, as in the kubeconfig a cluster gives its administrator | Nothing by itself: Kubernetes cannot revoke one. Remove the role bindings of its user. One of the group `system:masters` needs no binding: only a new certificate authority shuts it out |
| A sign-in (OpenID Connect, a cloud account) | End the sessions of the account at the provider. An ID token already given holds until it ends, about an hour for most |
| An access key or a service principal's secret | Delete it at the provider |
| A talosconfig | A new authority for the Talos API: `talosctl -n <control plane> rotate-ca --talos=true --kubernetes=false`, with `--dry-run=true` first ([CA rotation](https://docs.siderolabs.com/talos/v1.13/security/ca-rotation)) |

A new device starts empty: Android's backup and its transfer from one device
to another both leave Lookout out, as the key would not come along. Import
the files again, one identity per device, and end the old one's.

## Getting the config onto the device

The file must stand alone: certificates and keys embedded, no paths. The
recipe above gives that. For an existing context:

```bash
kubectl config view --minify --flatten --context=<name> > lookout-context.yaml
```

A file written that way in Windows PowerShell is UTF-16, which Lookout reads too.

Move it by USB or through the VPN, not by mail or chat, then in Lookout:
Settings, **Add a kubeconfig**, **File**. A talosconfig goes in from the
cluster's page, the same ways. There are four other ways in:

- **Paste** takes it from the clipboard, which other apps and keyboards may
  read: prefer the file.
- **From a Secret.** Cluster API, Kamaji, vcluster and others keep the
  kubeconfig of each cluster they make in a Secret of the cluster they run
  in: on the page of that Secret, **Add to Lookout** under its key opens the
  import. vcluster writes `https://localhost:8443` unless told otherwise:
  give the address of its Service or Ingress in the import.
- **Share or open with.** Lookout is in the share sheet and in "Open with"
  for text, for YAML and plain text files, and for files the device gives no
  type, which is what Android makes of most `.yaml` files and of a file
  named `config`. Pictures, documents and the like are never offered to it.
  The file is read once, up to 1 MiB, and kept in memory until you answer;
  what is not a kubeconfig, a talosconfig or an AWS config is refused with a
  sentence.
- **Scan** reads it from QR codes, with the camera, asked for at the first
  scan. No Google Play services are involved. The Scan screen also shows
  the command that draws the codes on the computer (see QR codes below),
  with buttons to copy it or send it there.

Whichever way it comes in, a config may also be base64, or the manifest of a
Secret that keeps it under one of its keys: Lookout takes the config out.

A config is never stored on its own: once the
app is unlocked a sheet shows its contexts, where each leads or what keeps it
from working, and **Add** stores those that are ticked. Closing the sheet forgets it. Nothing
read that way is logged or sent anywhere.

### QR codes

On the computer that has the kubeconfig and `kubectl`, Linux or macOS:

```bash
curl -fsSL https://raw.githubusercontent.com/aslafy-z/lookout/main/scripts/lookout-qr.sh | bash
```

It asks what to send: one context of the kubeconfig (Enter takes the
current one), all of them, the talosconfig (`$TALOSCONFIG` or
`~/.talos/config`) when there is one, and the AWS config
(`$AWS_CONFIG_FILE` or `~/.aws/config`) without its access keys, or with
those of the credentials file (`$AWS_SHARED_CREDENTIALS_FILE` or
`~/.aws/credentials`), when there is one (see [AWS profiles](#aws-profiles)).
In WSL, point `AWS_CONFIG_FILE` at the Windows file
(`/mnt/c/Users/<you>/.aws/config`) when the AWS CLI runs on Windows. It then shows the codes in the
terminal one at a time (Enter for the next) and clears the screen at the end; scan them with
**Scan** in Lookout, in any order. Nothing is written to disk, and nothing
else is needed: the script draws the codes itself, in awk, from bash, gzip
and od. To read it first, download it and run it with `bash lookout-qr.sh`.

The menu only shows when nothing is named. These skip it:

| Command | Shows |
|---|---|
| `... \| bash -s -- -c prod` | the context `prod` |
| `... \| bash -s -- -a` | every context of the kubeconfig |
| `... \| bash -s -- ~/.talos/config` | a file as it is: a talosconfig, another kubeconfig |
| `... \| bash -s -- -w` | the AWS config, its access keys left out |
| `... \| bash -s -- -W` | the AWS config and the credentials file, after a line `#lookout:aws-credentials` |
| `... \| bash -s -- -o codes` | SVG files in `codes/` instead of the terminal |

A context is read with `kubectl config view --minify --flatten`: the other
contexts are left out and certificate files are put inline, since paths
on the computer mean nothing on the device. A context that signs in with an
`exec` plugin keeps it: Lookout signs in in place of those of the
[clouds](#clouds), and any other needs
[an identity for the device](#an-identity-for-the-device).

One code holds 2953 bytes at most, and a kubeconfig with client
certificates does not fit: the one kind writes is about 5600 bytes, 3800
once gzipped. So the file is gzipped and spread over as many codes as it
takes; the terminal shows the largest codes the window holds, so a larger
window or a smaller font means fewer codes.

| Kubeconfig | Bytes | Codes |
|---|---|---|
| Token or exec plugin, one context | 300 to 2000 | 1 |
| Client certificate and RSA 2048 key (kind, kubeadm) | about 5600 | 3 in a 200 by 80 terminal, 6 in 100 by 50 |

Lookout also reads a plain kubeconfig of up to 2953 bytes from a single
code, so any QR generator fed a token kubeconfig works too. Each code
the script draws holds:

```
LOOKOUTQR1:<id>:<part>/<parts>:<data>
```

- `<data>` of all parts, joined in order, is the Base45 (RFC 9285) of the
  gzip of the file. Base45 keeps to the characters of a QR code's
  alphanumeric mode, so a code stays text every scanner returns as it is
  and carries 2864 bytes of the compressed file, against 2214 as Base64 in
  its byte mode.
- `<id>` is the first 8 hexadecimal digits, in capitals, of the SHA-256 of
  the file. It tells the codes of two files apart and checks the file put
  back together.
- `<parts>` is 64 at most, and the file 1 MiB at most once unpacked.

A QR code on a screen or on paper is the credential itself, for anyone who
photographs it: show it only for the scan, and delete SVG files once scanned.

Lookout keeps its own encrypted copy, so delete the file from the device and
empty the clipboard once the cluster shows.
