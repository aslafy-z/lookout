# Settings, sign-in and updates

Clusters, credentials, the demo and the app itself.

## Settings

Clusters from a kubeconfig file, the clipboard or QR codes
(**File**, **Paste**, **Scan**), which also take the AWS CLI's
`~/.aws/config` and `~/.aws/credentials` (see Cloud sign-in), encrypted with an Android Keystore key
([reaching-a-cluster.md](../reaching-a-cluster.md) has how the device reaches
the API server, which kubeconfig fields are read and the format of the
codes). A context stored already under the same name for the same server
takes the credentials of an imported file and keeps its settings (name,
color, read-only switch, pins, Talos pairing), whatever else either file
holds; the others are added, and the sheet says which is which. At an
address that is the device itself, which every k3s and kind writes under the
same name, it is the same cluster only with the same CA. A context
whose name is stored for another server is added as a second cluster: the
sheet names that server, and it starts read-only when the stored one is. Each context,
on the sheet and in the first run, says in amber when the certificate of its
server or of its OpenID Connect issuer is not checked, then the proxy it goes
through and who it acts as; and, for an address that is the device itself
(`127.0.0.1`, as k3s and kind write it), that the computer's is to be
given. When several are not checked, each has a short tag and what it means
stands once under them. One stored already also names what is not as
stored: that check, the proxy, the CA, the TLS server name, the identity. A stored file
Lookout can no longer open (the Keystore key that sealed it is gone, as
after a restore from a backup, or it no longer reads as a kubeconfig) is
listed under the clusters with when it was stored, why, and **Remove**,
which deletes it. Another app
can also share a kubeconfig, a talosconfig or an AWS config with Lookout, as text or as a
file, or open the file with it. What is picked, pasted, shared or scanned
waits behind the app lock, then a sheet lists its contexts with where each
leads or what keeps it from working (the field, its line, the fix; a file
that is not YAML, or holds a character YAML does not allow, such as a
pasted control character, is refused with its line), says when
it replaces a stored file and which cluster a talosconfig is paired with,
and stores it on **Add** only. The clusters of a kubeconfig come ticked, with
the rows of the first run: what is unticked is not stored, and leaves a
cluster already on the device as it is; one that cannot open cannot be
ticked; a new one can take a name, another address and a color. **Start read-only**, on, is
for the new ones. Once added, a cluster that came alone is tried: the sheet
shows its version and nodes, or why it does not answer, and **Use this
cluster** when another is in use. A talosconfig replaces the stored contexts
of its names, one by one, wherever they are stored: a context that comes
in again takes the place of the stored one and the clusters paired with it
keep it, a new one is added, and no context shows twice. Where two stored
files hold a context of the same name, the one with the same endpoints is
replaced, and none when no endpoints match. The scan asks for the camera when it
opens, takes the codes of a file in any order and says which parts are
still missing; under the camera it shows the one-line command that draws
the codes on the computer, to copy or send there. The `tls-server-name` of a cluster is the
name asked of the API server and checked in its certificate, and its
`proxy-url` (`http://`, `https://`, `socks5://`, with a user and a
password) carries every connection to that API server: lists, watches,
logs, shells and port-forwards. Each cluster has its own page: under
Connection, why the cluster in use cannot be read, when Now's nodes or
pods failed for a reason of the way or the credentials (the sentence of
Now, and the failure in its own words folded under Details; the other
sections then keep what they had or say "Not read" in gray, and do not
repeat it; discovery's failures are put in the same kinds), in amber that
the server's certificate is not checked (`insecure-skip-tls-verify`), that server
name and that proxy when the kubeconfig sets them, the proxy's password
masked, and until when the kubeconfig's client certificate is valid,
read from the file and never asked of the server, flagged as a warning in
its last 14 days and as a failure once it is over (the line of the
talosconfig certificate on the Talos page), or the same of its token when it
is a JWT that tells its end, in the last quarter of its life (14 days at
most); **New kubeconfig**, with File, Paste and Scan (the import says in
amber when the file does not hold this cluster, which then keeps the
credentials it has), once only a new one opens the cluster (credentials or a
client certificate refused or over, a server's certificate the config does
not trust, a stored file that does not read) or its certificate or token is
in its last days; its versions (Kubernetes, and
Talos when a talosconfig reaches a control plane), its integrations with their
switches and Rescan (a row whose integration adds a view, Argo CD apps,
Ceph or Alerts, opens it), Talos, Clear cache, and Remove, which drops
what was kept for the cluster. While Rescan runs its button is dimmed
and turns; when it ends, the line above the actions says what changed:
"6 integrations found · new: Argo CD · gone: Loki", "Nothing changed", or
why it failed, in the plain words of any read and the failing color.
Clear cache forgets what was read for the
cluster (the saved Now and Events, every read in memory, the integrations
found) and keeps the person's choices (pins, snoozes, recent
objects, switches, read-only, sign-in, talosconfig). A cluster that is not in use only offers to be used,
cleared, renamed or removed.
Under Safety, the cluster gets a color and Read-only. The color (red,
orange, green, blue, violet, magenta, or none, the default) fills the
status bar and draws a thin line on the edge of the tabs while the
cluster is in use, on every page and in the YAML editor, and shows as a
dot or a fill beside its name wherever a cluster is picked or a change
names it ("On ● name" under the title of each change sheet, and "On
name" as the title of the unlock); a cluster without one shows no mark.
Rename, in the menu of the page, gives the cluster a name of its own,
kept on the device with its other settings and never written into the
kubeconfig: a field opened on the name in use and selected, a clear icon, and "Use
the kubeconfig name" to go back (an empty field does the same). The name
shows wherever the cluster is named: Now's cluster pill and its sheet,
the rows of Settings, the title of the cluster page, the widget, the
headers of etcd and the Talos page, Browse's "N objects in" line, the port-forward notification, the line "On ● name" of each
change sheet, the target of each shell and forward, and the title of
each unlock. The cluster page keeps the context name in a line
under its title. Links still name the context, which is what other
devices know. Removing the kubeconfig forgets the names of its contexts.
Change address, in the same menu (in sight when the address is the device
itself, and under a cluster just added that does not answer), has the
cluster reached elsewhere than its kubeconfig says: an address with or
without `https://`, kept on the device and never written into the
kubeconfig, whose own then stands under Connection. The certificate may name
either address, or the `tls-server-name` when there is one. Saving forgets
what was read, as Act as does; the same file imported again keeps the
address, and a link names the cluster by either.
Act as, right after the sign-in and what may not be read, sets who every call to the cluster acts
as (`kubectl --as`): a user and its groups, a UID and extra fields under
Details, from the kubeconfig's `as` fields until changed, kept on the
device and never written into the kubeconfig. Change opens a sheet with
those fields (printable ASCII only, a header carries nothing else); saving
asks for no unlock, closes the cluster's shells and port-forwards, forgets
what was read as the identity before, as Clear cache does, and every
screen (Now, an object's page, a live log) reads anew; "Back to the kubeconfig's" returns to
the file's `as`. The user acted as shows wherever the cluster is named for
a change or a switch: "as alice" on Now's pill (before the server), its
compact line, the rail, the rows of the cluster sheet and Settings, after
"On ● name" on each change sheet, and in the subtitle of the unlock. The
access reviews run as that user too, so Access lists what it may read. A
role that may not impersonate is one failure of the cluster, told as
refused credentials are ("Act as refused", what to allow, the API
server's words under Details), never a list refused on each page.
A talosconfig is paired on import, by hand, or by name (`admin@lab` and
`lab`). App lock: fingerprint or screen lock when Lookout starts and when
it comes back after a chosen time away (right away to 15 min); turning it
on or off asks too. The lock is a window over every other one: a sheet, a
dialog or the YAML editor left open is under it, with what was typed kept,
and the setup of a widget is behind it too. While it is on, Recents shows no picture of the app
(Android 13 and later), whatever the time chosen: Android takes that
picture when the app leaves and never again while it is away, so one kept
for a short absence would show the last screen before the lock after a
long one. On return the system shows an empty page in the app's own
background until the app has drawn, the screen within the time chosen,
the lock after it.
Theme: Auto (the default) follows the device, Light and Dark stay put. The
switch applies at once, logs and YAML included, and the splash screen
already wears the chosen theme on Android 12 and later.
About, at the bottom: the versions of Lookout (build, channel, commit),
each copyable and all at once; Report a problem, which opens a GitHub issue
with those versions and the Kubernetes and Talos versions of the cluster in
use filled in, and nothing that names a cluster; credits and the open-source licenses of
every dependency, listed at build time by the AboutLibraries plugin.

## Screenshots

A page that shows credentials (a value of a Secret, its form
or YAML, the values of a Helm release, a locked file or type of Talos) is
kept out of screenshots (`SecureWindow`). When one is refused, a toast offers
Allow the next, for one screenshot within a minute while a credential shows,
or Always allow, which turns on Screenshots of secrets in Settings, under
Security, off by default. Android 14 and later tell the app of a screenshot
taken with the buttons of the device, refused or not, and show their own
note about it; before, there is no toast and Settings is the way. Recents
shows no picture of such a page even when they are allowed (Android 13 and
later).

## Limited access

Credentials bound to one or a few namespaces work.
When they cannot list across the cluster (the API server says so in a
`SelfSubjectAccessReview`, or answers 403), Lookout reads the same lists
in the namespace of the kubeconfig context (`default` when it names none, as
kubectl does, if it lets read what the cluster refuses) and in the namespaces added on
the cluster page, and merges them: Now, the search index, Events (a list
and a watch per namespace) and the object pages show what those
namespaces hold, with no failure line for the rest. A
`SelfSubjectRulesReview` per namespace tells which kinds it lets list, so
the others are not asked. A list refused as a whole, a kind without a
namespace (nodes, namespaces, storage classes) or one no namespace lets
read, is refused, never empty: its read fails as not allowed, as any
page that reads it says. Machines says once that nodes may not be listed,
with See access. When Browse found nothing and some kinds were refused, it
says that these credentials may not read everything, with See access, in
place of "0 objects"; nor does it count while a list it needs fails. A new
object is offered the namespaces read, an empty one too.
A cluster just added says it under its name, "Answers · Kubernetes v1.34.0 ·
reads shop only"; when nothing can be read before a namespace is named, or
nothing in the one its context names ("may not list pods in default"), that
line is amber and the field to name it is under it.
The cluster page lists, a row each, the namespaces read (the one of the
kubeconfig says so, and when its pods are refused, the added ones have Remove; a name where nothing may be
read, a typo most of the time, is not added and says so; the namespaces the
other contexts of the same server and user name, in the file kept or in one
imported since, are offered, a tap each), and names, a line each,
the lists refused across the cluster and the integrations Now cannot read.
The page of a workload (Deployment, StatefulSet, DaemonSet, ReplicaSet,
Job) or of a PodDisruptionBudget whose pods may not be listed shows the
rest of what it read (the Services in front of its pods too) and the
actions that need no pod (Edit, Delete and its sheet, Restart and Scale
where the kind has them; Logs, Shell and port forwarding need one), and
says under Pods (Pods covered for a budget), in a gray notice with See access, that these
credentials may not list the pods in its namespace. So do the pages
whose pods are a part of them: a Namespace (without its figures of pods
ready, failing and objects), a PersistentVolumeClaim (under Mounted by;
its Files says the machine that holds its files is not known), a
VerticalPodAutoscaler
(whose containers then show no requests of running pods), and a
Prometheus, PrometheusAgent, Alertmanager or ThanosRuler of the
Prometheus operator and a VMAlertmanager. A pod list refused for the
credentials themselves (a 401, a 403 for `system:anonymous`, a client
certificate refused at the handshake) fails the page with that notice,
as on a workload's, never as no pods.
On Now a refused list's tile (nodes, pods, warnings, Argo CD apps, Ceph)
says "Not allowed" in place of a count, and the other lists are still
looked at. When any list Now reads was refused across the cluster (nodes,
pods, events, Jobs, CronJobs, claims, workloads, a list of an
integration in use), or the read Now makes of an integration in use was
refused, an empty Now says "Nothing found in what you may read", never
"Nothing needs you", and a gray note under it ("These credentials may not
read everything") opens the cluster's access. Credentials held to some
namespaces are the exception: when each of them gave every list Now reads
there, an empty Now says "Nothing needs you in shop" (over two namespaces,
how many) without the note, and the tile of the nodes leaves. The note comes
back the day one of those namespaces refuses a list. Reads
made through a service or a kubelet (alert rules, volume fill) are not
counted. Until the access was read after the core lists and the events
answered (a list that answers and starts their watch counts, even with
nothing kept from before), an empty Now says "Checking…"; while the
nodes or the pods fail (offline, say), the headline last saved stays. A read made of several lists
(Flux, Velero, Kopiur, the scrapes of the monitoring operators, Helm's
two storages, the workloads short of pods) keeps the lists it may read
and fails as refused only when no kind the cluster serves answered;
with one of them refused, what it found is not all there is, and Now
does not call that quiet either. The widget does the same for its
headline and its tiles, and does not call a cluster quiet while its
access is not known. Search says in a gray line which kinds it did not
search because these credentials may not list them, and says only that
when the query's `kind:` is one of them. The cluster page says under
Access that the access is limited and to which namespaces, with a field
to add a namespace and Remove on each added one (the list is kept per
cluster); it names every other list refused across the cluster the way
kubectl does (`jobs.batch`), and the integrations in use whose read was
refused, so the line Now links from always lands on what it means. The
section does not show for credentials that may read all of it. A refusal
is not for good: the list is asked across the cluster again with a later
read, after 25 s at first, then twice as long each time, up to 5 min, so
what an API server refuses while it starts, or a role given meanwhile, is
read without anything to do. Clear cache or importing the kubeconfig
again asks anew at once. Writes, shells and port-forwards name their
namespace and are sent as before, behind the same gate.

## OIDC sign-in

A kubeconfig user that runs the kubelogin exec plugin
(`kubectl oidc-login get-token`, `kubelogin get-token` or
`kubectl-oidc_login get-token`) signs in from the device, which cannot run
the plugin: Lookout reads `--oidc-issuer-url`, `--oidc-client-id`,
`--oidc-client-secret`, `--oidc-extra-scope`, `--certificate-authority-data`,
`--insecure-skip-tls-verify`, `--grant-type` and `--listen-address` from
its arguments and does the flow itself. The plugins of the clouds are
next (Cloud sign-in). Any other exec plugin, and a
kubelogin without an issuer or a client ID, cannot be used, and its
cluster says why: its row reads "Sign-in needed: Lookout cannot run
<program>", and the whole sentence (a token or a client certificate
embedded in the kubeconfig works) waits under Details. The cluster's page
and the first run link to the recipe for an identity of the device's
own, opened in the browser
([An identity for the device](../reaching-a-cluster.md#an-identity-for-the-device)).

- **Device grant** when the issuer's discovery document has a
  `device_authorization_endpoint`: the sheet shows the code and the
  address, both copyable, opens the address in a Custom Tab on request,
  and polls the token endpoint as RFC 8628 says (the issuer's interval, 5 s
  more for good on `slow_down`, until the code expires). The address can as
  well be opened on another device.
- **Authorization code with PKCE** when the issuer has no device endpoint,
  refuses the device request, when the kubeconfig says
  `--grant-type=authcode`, or on request from the sheet. The redirect is
  the one of kubelogin, `http://localhost:8000` (then `18000`, or the ports
  of `--listen-address`), which Lookout listens on, on the loopback
  interface only, while the sign-in runs: a client registered for
  kubelogin needs no other redirect URI. The browser is then sent to
  `<application id>:/oidc` (`casa.nerds.lookout:/oidc` for Lookout),
  which only brings that app back.
- The ID token is the bearer token. With a refresh token (most issuers
  give one for `--oidc-extra-scope=offline_access`) it is renewed a minute
  before it expires, and once when the API server answers 401. When the
  issuer refuses the renewal, or the ID token expires without a refresh
  token, the reads stop and Now and the cluster's page offer **Sign in
  again**. An issuer that cannot be reached signs nobody out.
- **Where a person is when the sign-in ends**: any page that reads says
  "Signed out" with **Sign in**, which opens the sign-in over it. A sheet
  keeps what was picked or typed in it: its button says **Sign in**, and
  once that is done the sheet checks the change again and waits for its own
  button to be tapped. A log opens again by itself after a sign-in, and so
  does a terminal whose shell was unlocked already.
- The cluster's page shows the issuer, the client ID, who is signed in
  (the `email` claim, else `sub`) and when the ID token expires, with
  **Sign in again** and **Sign out**, which removes the tokens from the
  device. The claims are read without checking the signature: the API
  server checks it on every request.
- Tokens are stored encrypted like kubeconfigs, one file per cluster, and
  are never logged or shown: not in YAML, not in a copy menu.

## Cloud sign-in

A kubeconfig user that runs the exec plugin of a cloud
signs in from the device too. Lookout recognizes the plugin from the
kubeconfigs the clouds' own tools write, asks once for credentials, checks
them with the cloud, and makes the same token the plugin would:
| Plugin | What Lookout asks for | The token |
|---|---|---|
| `aws eks get-token`, `aws-iam-authenticator token` (EKS) | An access key (with a session token for temporary keys, and the role of `--role-arn` or `-r` to assume with STS), or IAM Identity Center: start URL, its region, account and role (and the role of `--role-arn` to assume with its credentials), then a code to approve; or the AWS profile the kubeconfig names, from an imported `~/.aws/config` | A presigned STS GetCallerIdentity URL naming the cluster (`k8s-aws-v1.`), signed on the device with SigV4, made again every 14 minutes (EKS takes it for 15) |
| `gke-gcloud-auth-plugin`, the `gcp` auth provider (GKE) | The ID and secret of an OAuth client of the Desktop type, created in a project of the person's; then Google's sign-in in the browser, for the `cloud-platform` scope | The access token, renewed with the refresh token a minute before it expires |
| Azure's `kubelogin get-token` (AKS) | A Microsoft Entra ID account, signed in with a code (the device code flow, tenant and client of the kubeconfig), or a service principal's tenant, client ID and secret | An access token for the cluster's `--server-id`, renewed with the refresh token (Entra ID rotates it) or the client secret |
| `doctl kubernetes cluster kubeconfig exec-credential` (DigitalOcean) | An API token | The cluster's own token, from the API as doctl gets it, made again before its `expires_at` |
| `rancher token`, `rancher auth get-token` (Rancher) | An API key | The key itself, through Rancher's `/k8s/clusters/` address |

The region of an EKS cluster comes from `--region`, `AWS_REGION` or
`AWS_DEFAULT_REGION`, its endpoint or its ARN, then the profile's
`region`. A Rancher kubeconfig that holds its token
(Rancher's default) needs nothing of this.

- **When it asks**: importing a kubeconfig, once past the first run, opens
  one sheet at most, for a cluster that signs in at a cloud and has no
  credentials yet: the only one, or the one in use. The others, and one
  left with Cancel, are for later: the cluster's row says "AWS
  sign-in needed" (Google, Azure, DigitalOcean, Rancher) with a **Sign in**
  button, in the first run and in the cluster switcher of Now, and Now
  and the cluster's page show a card "Sign in to AWS to reach this
  cluster" with the cluster and its region. How Lookout does it, the
  program the kubeconfig runs and where the credentials are kept, is under
  Details in that card and in the sheet.
- **What is checked**: nothing is kept before the cloud took it. STS
  answers GetCallerIdentity for the very URL of an EKS token, Google and
  Entra ID give their tokens, DigitalOcean gives the cluster's credentials,
  Rancher names the key's owner. A refusal shows in the sheet in the
  cloud's own words.
- **Renewal**: the token lives in memory, made again a minute before it
  expires and once when the API server answers 401; requests that go out
  together share one. When the cloud refuses the credentials (a revoked
  key, a spent refresh token, the same key refused again), the reads stop
  and Now, the cluster's page and wherever a person is offer to sign in
  again, as for OpenID Connect. A cloud that
  cannot be reached signs nobody out: the token is used while it lasts.
  The temporary credentials of an AWS role are kept in memory until they
  near their end, for the key or the sign-in and the role they were made
  from: another role is asked for at once, and signing out drops them.
- **The cluster's page**, signed out, starts with that card and leaves
  out what needs the connection (access, versions, integrations, Talos,
  node shell pods): the card is the one place that says why, and Rescan
  waits in the menu. Signed in, one row reads "Signed in to AWS as" the
  identity (the ARN STS gave, the account's email or username), with when
  the token renews and the kind of credentials kept (never their values),
  then the cluster's own name there (its ARN on EKS), and on EKS the role
  the token is made with (`--role-arn`, or the one entered in the sheet)
  on a row of its own, "Role assumed", whose Change opens the sheet where
  an access key's role is entered (IAM Identity Center assumes the
  kubeconfig's); only those three copy.
  The row's menu has **Sign in again** and **Sign out**, which deletes the
  credentials from the device; refused credentials are deleted from the
  page's menu. EKS, GKE, AKS and DigitalOcean clusters have no Talos row:
  their machines are the cloud's.
- Credentials are stored encrypted like kubeconfigs, one file per cluster,
  typed into masked fields that the screen's saved state never holds, and
  never logged or shown again. Removing the kubeconfig deletes them. The
  read-only switch and the path of writes are those of any cluster.
- **AWS profiles**: `~/.aws/config` comes in the ways a kubeconfig does
  (the QR script's AWS entries, a file, the clipboard, a share), its
  credentials file only when it is chosen too. The import sheet lists each
  profile with the way it signs in (IAM Identity Center with its role and
  account and start URL, an access key, a role assumed with either) or why
  a device cannot (`credential_process`, `credential_source`, a web
  identity token file, an MFA code, an external ID, a chain of roles), says
  how many profiles hold an access key, and the lines it skipped. Only the
  settings a sign-in uses are kept, encrypted in one file. The sheet of an
  EKS cluster whose kubeconfig names an imported profile (or none, with a
  `default` profile) starts from it: what it is and one button, **Get a
  code** or **Check and keep**, with **Enter other credentials** for the
  form. When the profile was not imported, the sheet says so with **File**,
  **Paste** and **Scan**; a scan closes the sheet and the import opens it
  again. A profile whose access key is in the credentials file left on the
  laptop gets the form, its role filled in. Settings lists the imported
  profiles, with **Remove**. [reaching-a-cluster.md](../reaching-a-cluster.md#aws-profiles)
  has every shape.

## First run

A first start with no cluster opens on a welcome, which
says what Lookout does and offers **Add a cluster** or **Explore a demo
cluster**. It is not shown again: each of its choices has its own place
in Settings.

- **Add a cluster**: a kubeconfig from a file, the clipboard or QR codes,
  or shared from another app.
- **Clusters found**: every cluster of the kubeconfig, ticked. What is
  unticked is not stored, credentials included. Contexts that differ by
  their namespace only (the same server, reached the same way with the same
  credentials) are one row, "prod" with "3 namespaces · shop, billing, ops":
  one cluster is stored, under the context already on this device, else the
  one without a namespace, else the one in use, and the others' namespaces
  are read with its own when the credentials may not list across the
  cluster. One removed by hand on the cluster page stays off when the file
  is imported again, and the row does not count it; a name new in the file
  comes in. The pencil gives a name (a cloud's long context starts with the
  cluster's own; two rows never start with the same one) and a color, and
  keeps the contexts of a row apart, a cluster each. One
  that cannot open says why and cannot be ticked. **Start read-only** is
  on for all of them; each has its switch on its page afterwards.
- **Clusters added**: Lookout tries the one in use and shows its
  Kubernetes version and nodes, or why it does not answer, with Retry and
  the setting of the device that may help (VPN, date), and **Add a
  kubeconfig** goes back to the ways in. Another can be picked to open
  first, and one that signs in has its **Sign in** button.
  Under "Optional": the talosconfig, once the cluster's nodes report Talos
  or could not be read (not when the credentials may not list them), the app lock and, on a build that follows a
  release channel, automatic updates.

## Demo cluster

"Explore a demo cluster", on the welcome of the first
run and in Settings under **Add a kubeconfig**, adds `lookout-demo` and
puts it in use: a small homelab held in the app (six machines, media, home
automation, monitoring, PostgreSQL, Argo CD, cert-manager, a Gateway, Rook
Ceph) with its problems to find: a crash-looping pod, a pod nothing can
schedule, a failed backup Job, two firing alerts, a photo library filling
up and a database volume nearly full. It is the Docker Talos
demo of `mise run dev:demo` as `dev/demo/capture.py` read it, its times
moved at every read so it stays as old as it was then. Every screen runs
on it as on a cluster: discovery, Now, workloads, pods with a few log
lines per container, events, search, the integrations' pages. It is read
only and offline: every change, shell and port-forward is refused with
"The demo cluster is read-only", and nothing reaches the network. A
change is refused after its dry run, which the demo answers: the sheet
shows the request and what it would change, asks for the screen lock, and
then says the demo took nothing. In `media`, where a webhook that fails
closed is down, the dry run of a change it checks (a Restart, a claim) is
refused in the API server's words, as on a cluster. What an Argo CD app manages names it, as
on a cluster where Argo CD syncs. Its
Secrets hold obvious fakes (`demo-fake-<key>`), but the certificate of a TLS
Secret, made for the demo and signed by a key nobody has. Its six machines answer
as Talos machines with their own talosconfig paired: Machines, each
machine's page and tabs, its resources (every type that holds no secrets, all
of them on `cp-1` and `worker-1`, the light ones on the others), etcd,
services and their logs, events, processes, sockets, mounts, and a few
directories and files of each (`/etc`, `/etc/hosts`, a program, of which
the Files screen shows its size and type; no machine in Docker holds an
image). Reboots, restarts, etcd changes and the debug shell are refused
like any change. The kernel log is empty (in Docker it is the host's),
and there is no metric store (its queries follow a time range a canned
answer cannot). Its VictoriaLogs answers the history of a log from the
lines held: those of the current run and of the run before, and of each
earlier run of a container that restarted, so the history of the
crash-looping pod shows its error once a run. Its kinds are explained as
on a cluster: its CRDs carry their upstream schemas and the built-in
groups their OpenAPI v3 documents, so a kind's Schema page, a CRD's
Schema tab and the fields a new object starts with work in the demo. A
"Demo" tag follows its name on Now, in the cluster sheet, in Settings and
on its page, whose Remove takes it out of the list; importing a kubeconfig
puts the new cluster in use in its place.

## Updates

Off by default; a switch in Settings makes Lookout follow the
GitHub releases of its own channel (see Releases). The card also shows the
installed build and channel, and checks, downloads and installs on request.
"What's new" unfolds what the edge build that waits changes, new, fixed and
faster, or without one what the installed build changed; the notifications of
a build that is ready and of one just installed tell its first five.
With the switch on, a release downloaded in the background waits for
Lookout to be on screen: the next start of Lookout begins its install
(once per release and start), or Install on its notification does.
Android asks to confirm every install. When the phone blocks installs
(a device policy, the "Install unknown apps" switch, Samsung's Auto
Blocker), the card says which and opens the closest setting, with the
release page as the other way. Android then closes Lookout; from
Android 17 it opens it again by itself. Before, it leaves the person where
they were before Lookout, so a heads-up notification, "Lookout updated to
<version>", opens it again on a tap; it goes once Lookout is opened.
Either way, the first screen of the new build is the view the person
left: the cluster, the tab, the pages opened over it, the list width
held and the docked log as they were, behind the app lock when it is on.
That holds for any install over Lookout (an update from the app, a file,
adb), within an hour of leaving the view; a later start, or one without
an install since, opens on the tabs as before. The view keeps its pages
up to the last one the new build still has; a page whose object is gone
says so as it does at any other time. A shell, a Velero file (a request
written to the cluster), a Secret and a Helm release (read from its
Secret) never reopen without a tap: the view stops on the page under
them. A Talos file or resource type that needs
the device unlock reopens locked, its unlock waiting for a tap on
Preview or Show. Views come back, not dialogs, sheets,
filters, scroll positions or a confirmation, and nothing revealed comes
back revealed; a YAML text typed and not sent is kept for the next Edit. A newer release also shows a toast over every screen but Settings, with
Update and a cross; swiping it aside either way does what the cross does.
After Update the toast stays: the share downloaded
turns in place of Update, then a spinner while Android takes the install,
until its prompt. A download or an install that fails gives Update back,
with why in one line ("This device is offline: try again once it is
back."); a check that fails is said in Settings only.
