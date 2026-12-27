# Writes and the shell

Writes are few and guarded: restart, scale (Deployment, StatefulSet, and a
ReplicaSet no Deployment owns),
deleting an object of any kind (a pod is recreated by its controller, or
gone for good when nothing owns it, as its confirmation says), force
deleting a pod stuck past its grace period, what kubectl does to a node
(drain included), a
CronJob and a workload's rollout, edits shown as a diff (one field, one key
of a ConfigMap or a Secret, or the whole object as YAML, sent as a patch of
what changed), new objects created from YAML, and what each integration's
own tool does:

- Scale reads the live count of the scale subresource when the sheet checks
  it and again when it is sent, and sends a merge patch held to the
  `metadata.resourceVersion` it read. When the cluster has another count than
  the page showed (an autoscaler moved it), the sheet says so and counts from
  the live one; a count that moves between the check and the send is refused
  ("nothing was sent") and the sheet starts again from the new count. A
  conflict from the status alone (a pod got ready) is sent again on a new read.
- Scale to 0: the check says in amber that no pod is left, with the Services
  that then answer nothing: those that lead to these pods and to no other one
  that runs. When that cannot be told (a list that is refused, a selector with
  expressions) it says that the app stops, and names no Service.
- Scale, on a workload Lookout took to 0: "Back to 3, as before" sets the
  count it had, which nothing on the cluster tells. It is kept on the device
  (`store/ScaledDown.kt`) until the workload is scaled up from the app or its
  cluster is removed.
- Scale, on a workload a HorizontalPodAutoscaler targets: the sheet says the
  autoscaler sets the replicas, between its min and max, and that a count
  set here is undone at its next sync; at 0, that the autoscaler stops until
  someone scales the workload up again. "Change the autoscaler's range
  instead" turns the sheet to Edit range, the same change the autoscaler's
  own page offers: its min and max stepped apart (the min at least 1, or 0
  with an Object or External metric, which Kubernetes takes since 1.37, at
  most the max), dry run, the exact request (a merge patch of
  `spec.minReplicas` and `spec.maxReplicas`) and the device unlock. A scale
  sent anyway goes as any other.
- A StatefulSet scaled down, from Scale or an edit of its replicas, whose
  `persistentVolumeClaimRetentionPolicy.whenScaled` is `Delete`: Kubernetes
  deletes the claims of the replicas it stops. The check says so in amber,
  with how many volumes lose their data by their reclaim policy. The range of
  an autoscaler of such a StatefulSet says the same: for a maximum under the
  replicas that run, which stops those above at once, and for a lower minimum,
  which lets it stop more later (not when its `scaleDown` policy is `Disabled`).
- A quota that has no room for the pods of a change (`kube/QuotaRoom.kt`):
  the API server takes the change of the workload and refuses its pods
  later, so the check of a scale up, a restart, a rollback, "Run now" and an
  edit of the pod template or of the replicas also reads the ResourceQuotas
  of the namespace, and the sheet says in amber how many of the new pods
  have room and which cap stops them ("Quota compute has room for 1 new pod
  of 3: limits.memory, 14Gi of 16Gi used."). The pods the workload is still
  short of count too. A rollout is told only when it starts a new pod before
  it may stop an old one (`maxUnavailable` rounds down to none, as with the
  default strategy and three replicas or fewer), as it then waits for room.
  Nothing is said of a quota with scopes, of a resource the pod template
  does not name (a LimitRange may set it), nor when the quotas may not be
  listed.
- A LimitRange that refuses the pods of a change (`kube/LimitBounds.kt`):
  accepted the same way, and then no pod starts. The check of an edit of the
  pod template (a CronJob's too) and of a rollback reads the LimitRanges of
  the namespace and names in amber the bound and who is out of it
  ("LimitRange bounds refuses these pods: a container may have 1Gi of memory
  at most, web has 2Gi."), in place of the line on the quota. Only what the
  template says is compared, as the range gives its defaults to the rest;
  the ratio of limit to request is not checked.
- Nodes: Cordon or Uncordon, whichever applies (`spec.unschedulable`), as
  `kubectl cordon` and `kubectl uncordon`. Nothing is drained.
- Nodes: Drain, as `kubectl drain`. The sheet opens on the plan, read from
  the node, the pods bound to it and the cluster's PodDisruptionBudgets: the
  cordon, then each pod to evict with its controller; DaemonSet pods and
  static (mirror) pods are left on the node and listed with why; a pod with
  an `emptyDir` volume is flagged, its data is lost for good; a pod a
  PodDisruptionBudget allows no disruption for names that budget. A budget that
  keeps every pod it covers (one replica and `minAvailable: 1`,
  `maxUnavailable: 0`) never lets one go: the row says until when, more
  replicas or a looser budget, and so does the end of the drain. A pod that
  several budgets cover names them all: the API server refuses its eviction,
  whatever each allows, until only one does. One an
  operator made (CloudNativePG, Rook) is told as the others, as its operator
  changes it while the node drains. When no other node can take the pods to
  evict (every one cordoned, not Ready, or with a NoSchedule or NoExecute taint
  none of them tolerates), an amber sentence says they will stay Pending; the
  drain stays possible. When only some of them have nowhere else to run, the
  sentence counts them and each row says why: a volume that no other node
  reaches (a disk of the machine), a node selector or a required affinity that
  picks no other, others that are closed for now, or others that each have a pod
  it stays away from by a required anti-affinity, as when it takes a node per
  copy. A line counts the
  workloads that are down while their pods move, as no other node runs a
  ready copy of them, and the row of each says so; the pod of a Job is not
  one. The row of a pod of a Job says what its eviction costs, as the Job
  counts it as a failed pod: a try, its index, or the whole Job when it has
  too few tries left for all its pods on the node or its `podFailurePolicy`
  says so; an amber line counts the Jobs
  that fail. A rule that ignores `DisruptionTarget` costs nothing. Once the dry runs are
  back, what the pods on the nodes open to them ask for is read, ten nodes at
  most, and an amber sentence counts the pods that may not fit there and what
  is short (`cpu`, `memory`, pod slots, a GPU): it says may, as the scheduler
  can place them another way or an autoscaler add a node. An amber sentence is
  there too on a node whose kubelet does not answer: its pods stay
  Terminating and the drain waits for them until it is back. Pods
  without a controller are skipped unless "Also delete pods without a
  controller" is ticked (off by default): nothing starts them again. A pod
  that has finished is evicted like the others. The cordon and every
  eviction (`POST .../pods/<name>/eviction`, the dry run asked for in the
  query and in the Eviction's `deleteOptions`) pass a server-side dry run,
  which already tells which evictions a budget holds (when they do not all
  pass, a row for each answer with its count); one a busy API server
  turned away (a 429 that names no budget) is told apart and does not stop
  the drain. After one screen lock the node is cordoned and the pods are
  evicted one after the other, each with its own line: evicting, stopping,
  gone once a re-read of the node no longer finds it (every 2 s), held with
  the API server's words on a 429 that names a PodDisruptionBudget as its
  cause, turned away by a busy API server on a 429 that names none (API
  Priority and Fairness: "the API server is busy, try again", in amber,
  never told as a budget), or failed. While the run goes on, a pod held or
  turned away is asked again every 6 s, as `kubectl drain` does; the run
  ends once no pod has moved for 10 minutes. A try that gets no answer (the
  phone changes network, a 5xx) leaves the pod held for the next one, and a
  look at the node that fails so, or on a busy API server, is made again, up
  to 30 in a row. A held, turned away or failed pod has
  Retry: during a run the run takes it up; otherwise it asks for the screen
  lock, and a lock turned down leaves the pod as it was, with what held it,
  in the drain sheet and in the sheet of a Talos reboot that drains first.
  Over Stop, the sheet counts the pods gone and the ones held, as the
  notification does. The pods held, turned away or refused are listed first,
  and the ones gone are only named, under the others. A pod that stops says
  how long it has when that is over a minute
  (`terminationGracePeriodSeconds`), and that it is still there once that
  time is past by 30 s.
  Stop sends no further eviction. Once the node is cordoned its pods are
  read again, and a pod scheduled there since the plan was read is checked
  by a dry run, added and evicted too, as `kubectl drain` lists the pods
  after its cordon; only a pod a controller starts again and without an
  `emptyDir` is added, the ones the sheet would have warned about stay. A
  read that fails or is stopped is tried again by the next run. Each
  Eviction carries the pod's UID as a precondition, so a pod that took the
  name since the plan is never evicted in its place. The node stays cordoned
  afterwards. Once something was sent the sheet closes with its button only,
  and the page's action bar says how the drain ended: in the OK color only
  when every pod is gone; as a turn-down when every pod left is held by a
  PodDisruptionBudget (amber, "Drain held by a PodDisruptionBudget": how
  many pods could not be evicted, which budget, and to drain again once it
  allows a disruption, with Retry and the budget's page); amber when some
  left and others did not, or when every pod left was turned away by a
  budget or a busy API server, with how many are left and why (held, turned
  away by a busy API server, refused, still stopping, not evicted); red when
  none left the node for another reason or the run stopped before the
  cordon, in the API server's words then. A run the person stopped with
  Stop is no failure: amber, "Drain stopped", with how many pods are left
  and why, or, stopped before the cordon was answered, that no pod was
  evicted and the node may be cordoned. A drain before a Talos reboot that
  stopped there is told the same way, its title saying the reboot was not
  sent ("Drain not finished, reboot not sent", "Drain failed, reboot not
  sent", "Drain held, reboot not sent", "Drain stopped, reboot not sent",
  or "Stopped, reboot not sent" when Stop came after every pod was gone)
  and its body how to reboot after all: held, with the drain once the
  budget allows a disruption; otherwise again with the drain to finish
  it, or without the drain. No Retry, as draining alone would not
  reboot. A drain goes on when the person leaves the app or the screen goes
  off: a foreground service holds it, with a notification that says how
  many pods are gone and held, comes back to the sheet on a tap, and has
  Stop. Notifications are asked for before the unlock; refused, the drain
  runs without one. When it ends out of the app, a notification with a sound
  (a channel of its own, as the one of a drain that runs is silent) says how,
  in the words of the page (with the app lock on, neither names the node or a
  pod, as the widget). A tap on it comes back to the sheet, or opens
  the page of the node, in its own cluster, once Android ended the app
  meanwhile; coming back to the sheet by itself takes it away. Swiping the app away ends it where it is, and
  Drain again goes on from there.
- CronJobs: Run now, as `kubectl create job --from=cronjob/x` (a Job named
  `<cronjob>-manual-<epoch seconds>`, at most 63 characters, owned by the
  CronJob and annotated `cronjob.kubernetes.io/instantiate: manual`); once it
  is created, the bar offers to open the new Job. Its check says in amber when a
  run of the schedule is under way and the CronJob lets one at a time (`Forbid`,
  `Replace`): its controller does not hold back one started by hand. An earlier
  one started by hand is not told, as the CronJob does not list it.
- CronJobs: Suspend or Resume, whichever applies (`spec.suspend`). The check
  of a Resume says in amber when a run came due meanwhile, as the controller
  starts one at once, unless `startingDeadlineSeconds` is over.
- Deployments, StatefulSets, DaemonSets: Roll back to an earlier revision, as
  `kubectl rollout undo --to-revision`. The sheet says in one line from which
  revision to which, with the images that change ("Revision 14 → 13 · image
  1.5 → 1.4"), and lists the earlier ones, newest first,
  each with its age, its images, what differs from now as short tags
  (`image`, `env LOG_LEVEL`, `limits`: the names of `kube/Revisions.kt`, never
  a value) and its `kubernetes.io/change-cause` when set: the previous one is
  picked, a tap picks another, and the dry run and the request follow the
  pick, with a diff of the workload now and as the dry run returned it, as an
  edit has: what each field was and will be. An older revision taken again by a roll back has a new number and the
  date of its first time: its age is left out. The check also asks for the
  ConfigMaps, Secrets and claims that the picked revision needs and the
  running one does not (their metadata only), as a ConfigMap named by its
  content is often pruned since: one that is gone is told in amber, "the pods
  of this revision do not start without it". A Deployment's
  revisions are the ReplicaSets it owns, by
  `deployment.kubernetes.io/revision`; the request is a JSON patch that
  replaces its pod template with that ReplicaSet's, less the
  `pod-template-hash` label, refused while the Deployment is paused, as
  kubectl does. A StatefulSet's and a DaemonSet's are their
  ControllerRevisions; the request is the strategic merge patch the revision
  holds (`.data`), which replaces the pod template. Either is refused when the
  revision moved since the page read it. A workload without an earlier
  revision has no such action. It stays in the menu of the action bar, but
  for a rollout that failed or that brings a pod that fails: there it is a
  button, the first of the changes.
- Deployments: Pause rollout or Resume rollout, whichever applies
  (`spec.paused`), as `kubectl rollout pause` and `resume`, in the menu too.
  A paused Deployment keeps its running pods and holds a change to its pod
  template until it is resumed; its page says Paused in the rollout block.
- What a restart, a roll back or an edit of the pod template does to the pods
  is on the sheet in one line (`kube/PodTurns.kt`), counted as the controller
  does: "Replaces 10 pods, 5 at a time" for a Deployment, `maxUnavailable`
  rounded down and `maxSurge` rounded up; both rounded up for a DaemonSet; one
  at a time for a StatefulSet, or its `maxUnavailable`. A pod alone says
  whether the new one comes first. The line says it too when all go at once
  (`Recreate`), when a `partition` leaves some ("Replaces 3 of 5 pods, from
  db-2 up, 1 at a time"), and when none is replaced: paused, `OnDelete`, no
  replica. The count of a DaemonSet comes from its status; without it the
  sheet says that its update strategy decides.
- A restart that may not bring what was pushed last says so under that line
  (`kube/ImageKept.kt`): "imagePullPolicy IfNotPresent: a machine that has
  web:latest keeps its build". Only for an image named by a tag without a
  digit (`latest`, `stable`) or without a tag, which its `imagePullPolicy`
  does not pull again; a version, a commit or a digest names one build.
- ConfigMaps and Secrets: Restart readers (`kube/ReaderRestart.kt`), while a
  Deployment, a StatefulSet or a DaemonSet runs with what it read before the
  last change: from its environment or a file mounted by `subPath`. One that
  reads it from a volume gets the change by itself and is not offered. The
  sheet lists them, all picked, and any can be left out. Each gets what
  `kubectl rollout restart` sends, one after the other, once the dry run took
  every one. A line for each says what becomes of its pods (`PodTurns`); a
  paused Deployment is refused. When one is refused as they are sent, the sheet says
  which were restarted, and "Check again" goes on with the others.
- StatefulSets with `volumeClaimTemplates`: Grow volumes, in the menu, asks
  for one size for the bound claims of one template (a set with several picks
  which). It names the claims that ask for less and leaves the others, those
  a scale down left behind too, unless the set is scaled to none. Each
  is read, checked and sent on its own, at the version read, as the size
  form sends one; when one is refused the sheet says which, and which took
  it. A StorageClass that does not allow expansion refuses them all. The API
  server refuses a change of the template: a replica added later starts with
  the size in the manifest, and the sheet tells how to change that one.
- StorageClasses without `allowVolumeExpansion`: Let its volumes grow sets
  it, and the claims of the class can then ask for more room. Not offered for
  a provisioner that grows none (`kubernetes.io/no-provisioner`,
  `rancher.io/local-path`); the sheet says that the cluster does not tell
  whether another can. The page of a claim that fills and may not grow opens
  its class.
- ReplicaSets: one a Deployment owns says so at the top of its page, in a
  banner that opens the Deployment, and offers no change, Edit included: the Deployment
  would put it back. One that stands alone has Scale and Edit; a Scale sent
  for an owned one is refused before it reaches the cluster.
- Any object but a Node (its page is the machine's), a ReplicaSet a
  Deployment owns and a Backup of Velero (told below), built-in or custom:
  Delete, last in the menu of the bar, in the
  error color; on a pod it is Delete pod and keeps its button, and the sheet
  says what follows: another pod by its controller, none for a bare one, the
  same one again for a static pod (its kubelet runs it from a file), nothing
  stopped for one that has ended, as an evicted pod. The Job of a pod counts
  it as a failed try, and the check says in amber when it has none left
  (`status.failed` has reached `backoffLimit`): the whole Job then fails. A
  Job that ignores some exit codes (`podFailurePolicy`) gets no such line. The sheet
  lists what becomes of the things around it, a group for each and a row a
  kind or an object. "Deleted with it": the objects it owns at any depth, by
  kind with their count, from the index Search follows `of:` through (read
  again when the sheet opens); for a Namespace what it holds; for a
  CustomResourceDefinition how many objects of its kind go too (listed in
  its stored version, `> 500` past that), and what these own. "Not counted": custom kinds,
  which are not in the index, and the kinds the credentials may not list or
  whose read failed. When claims go with it (a namespace, a database whose
  operator owns its claims), their volumes are counted by reclaim policy:
  those that go, with a red line that says how many lose their data, and
  those that stay. A StatefulSet says under "Stays in the cluster" how many
  claims it leaves. For a PersistentVolumeClaim, its volume with its
  `reclaimPolicy`, under what the policy does with it (with Delete, a red
  line says that the data is lost), and "Holds it until gone", the pods
  that still mount it; credentials that may not list the pods of its
  namespace get the volume all the same, and a gray notice saying so. When
  the claim cannot be read, the sheet says in red that what becomes of its
  data is not known, and why. A claim no pod mounts says under "Still named by" which workloads would (one
  scaled to 0, a CronJob between two runs), and its owner (a database that is
  hibernated): they start no pod without it, but for a StatefulSet, which
  makes a new and empty claim in the place of one it made. A ConfigMap or a
  Secret says there what reads it, the workloads that name it without a pod now,
  and for a Secret the Ingresses, Gateways and routes that serve with it, with
  the namespace of one that is of another. The kinds that may name it and could
  not be read are under "Not counted". For
  an Argo CD Application with the `resources-finalizer.argocd.argoproj.io`
  finalizer (or its `/background` or `/foreground` form), the sheet says
  first, in red, that Argo CD also deletes what the app deployed, counts it
  by kind from its status, and asks for the app's name to be typed; without
  the finalizer those kinds are under "Stays in the cluster", with why. It
  also says that Argo CD will wait for approval when an object asks for it.
  For an ApplicationSet the sheet reads the Applications it owns, which go
  with it: it counts them, tells the same of what each deployed by that
  app's own finalizer, and asks for the name of the set to be typed when
  one has the finalizer or when they could not be read.
  A Flux Kustomization is told the same way, from its inventory: what it
  applied goes when it prunes or when its `deletionPolicy` says so, and stays
  when it is suspended, with why; one that applied other Kustomizations or
  HelmReleases says that what these deployed goes too. A HelmRelease takes
  its Helm release with it unless it is suspended; what the release installed
  is counted when helm-controller keeps an inventory of it.
  An object of Crossplane is told by its shape, as its kinds are each
  cluster's own: a managed resource says in red what its provider deletes
  outside the cluster, by its external name (what it applied for an Object,
  the Helm release for a Release), or why that stays (`managementPolicies`
  without `Delete`, `deletionPolicy: Orphan`); a composite counts what it is
  made of, and a claim its composite. A paused one says that nothing goes
  until it is resumed.
  A NodePool of Karpenter says in red how many machines Karpenter drains and
  stops with it, and a NodeClaim which one. A Database of CloudNativePG says
  whether PostgreSQL loses it with its data, by its `databaseReclaimPolicy`,
  a Publication and a Subscription whether the replication ends, a
  DatabaseRole whether what signs in with it no longer can, and an
  ObjectBucketClaim whether its bucket goes with all it holds, by the
  `reclaimPolicy` of its ObjectBucket.
  A PushSecret of External Secrets says in red what it erases from its stores,
  by its `deletionPolicy`, or that it stays there. So does a Secret that such
  a PushSecret names: since External Secrets 2.3 what was pushed from it is
  erased at the next refresh that does not find it, which leaves the time to
  put it back. For one that picks its Secrets by label, the sheet says that
  the push of the others may erase it, or that it stays in the store for good
  when no other is left, from the labels of the Secrets of the namespace.
  A ClusterPushSecret says the same of the PushSecrets that go with it, with
  how many namespaces have one.
  A Secret that holds a key of Sealed Secrets says in red that what was sealed
  with it opens with no other key, and its name is typed, as it is when its label
  could not be read; a SealedSecret made not to own its Secret says that the
  Secret stays. The sheet of a Secret says what every integration says of it.
  A VolumeSnapshot says in red that its data goes with it, or that it stays,
  by the `deletionPolicy` of the VolumeSnapshotContent it is bound to; one of a
  group snapshot says that it goes once the group is deleted. A content deleted
  by itself says that it stays, with its data, until its VolumeSnapshot is
  deleted, or for good when that one is gone already.
  A CephBlockPool, a CephFilesystem, a CephObjectStore and a CephCluster say
  what Rook waits for, then deletes in Ceph, or that it stays, by the field of
  the spec that keeps it. In red: a filesystem, whose files outside of a
  volume do not hold it back, an object store, whose buckets Rook does not look
  at when it cannot get its access to it, a pool with the annotation
  `rook.io/force-deletion`, whose images go with it, and a cluster whose
  `cleanupPolicy` confirms that its disks are wiped, or leaves its volumes out.
  A Volume of Longhorn says in red that its data goes with every copy, and a
  Backup or a BackupVolume that the store loses it too, or that it stays there
  when the label `longhorn.io/delete-custom-resource-only` says so. A RecurringJob
  says that what it made stays, with no job left to delete the old ones.
  A ScaledObject of KEDA says how many replicas its workload stays at, in red
  when it has none, or how many KEDA sets it back to with
  `restoreToOriginalReplicaCount`, in red when that is none; a ScaledJob says in red how many of its Jobs
  run and stop with it.
  A Namespace says in red which of its objects take something outside of it
  with them, counted by kind: the Applications, Kustomizations and
  HelmReleases that deployed elsewhere, the VolumeSnapshots, the Snapshots of
  Kopiur and the ObjectBucketClaims whose data goes, the PushSecrets that erase
  what they pushed, and the objects of Rook and of Longhorn
  above; a kind that could not be read is under "Not counted". A CRD says how
  many of its objects do, as its delete is that of each one: the machines of a
  NodePool and the databases of a Database count there too, and when it has
  more than 500 the sheet says that these are the first ones. The claims and
  the managed resources of Crossplane are found by the categories of their
  kinds in API discovery (`IntegrationModule.reachingOf`), 40 kinds at most:
  the others are told as not read.
  A Namespace or a CRD asks for its name to be typed too
  before the button wakes, and so does an Argo CD app, a Kustomization, a
  HelmRelease, a NodePool, a Database, an ObjectBucketClaim, a PushSecret, a
  Secret whose copies are erased, one of these of Longhorn, an object of
  Crossplane or one of these of Ceph until its read says that nothing it made goes.
  The button also waits until what goes with the object is read, or could
  not be, for every kind but a pod. Past 20 seconds it wakes, and the
  sheet says in red that this is not known yet. The request is `DELETE` on the object with
  `DeleteOptions` `propagationPolicy: Background`, as kubectl sends, and
  the UID the page read as a precondition, so an object that took the name
  since stays; the dry run is asked for in the query and in the options,
  since the API server reads a delete's options from its body. Once sent,
  the notice says whether the object is gone, still within its grace
  period, or held by finalizers (named), and its page says Deleted with
  Back once it is gone. An object being deleted says so as its headline,
  for how long and which finalizers hold it; its Delete is dimmed. The two
  finalizers Kubernetes takes off on its own are told by what they wait
  for, not named: a claim goes once no pod mounts it, a volume once its
  claim is gone. Any other that holds it past that is named after. The page of such a claim says whether its data is deleted
  with it.
- Pods: Force delete, in place of Delete pod once the pod is being deleted,
  dimmed until its grace period is over: `gracePeriodSeconds: 0`, as
  `kubectl delete --grace-period=0 --force`. The sheet warns that the
  containers may still run on the node, out of sight, and that a
  StatefulSet may start a pod of the same name elsewhere meanwhile, and
  names the finalizers that still hold the pod: Lookout never removes
  finalizers, of any kind.
- Any object: Edit, the first change in the bar. It opens the list of the
  edits its kind takes, one line each, with Edit YAML last. A quick edit is a
  short form prefilled from the object, with a back arrow to the list: a
  refusal shows under the field it is about as it is typed, the keyboard's
  Done key sends the edit to the dry run like the button, and the button
  stays above the keyboard. Leaving the confirmation without sending comes
  back to the form as it was. The quick edits:
  - Image (Deployment, StatefulSet, DaemonSet): the image of one container
    of the pod template, init containers included.
  - Environment variable (same kinds): set, add or remove one plain `value`
    of one container. A variable that takes its value from `valueFrom` (a
    Secret, a ConfigMap, a field) is refused, and the form says where the
    value lives.
  - Requests and limits (same kinds): the CPU or memory request or limit of
    one container, set or removed. The card of a workload whose container is
    killed for memory, or not ready with its memory at the limit, opens it on
    that limit ("Raise memory limit"), when the
    container sets one, or got that of its namespace, and no operator owns the
    workload. Under a request or a limit that is not set, or about to be
    removed, the form says what takes its place: the container's limit for a
    request ("Same as the limit: 2Gi"), else what a LimitRange gives
    ("Namespace default: 512Mi"). With a metrics store
    known to answer for this cluster alone (`SharedStore.own`), the form says
    what a pod's container used of it in the last 7 days, on average and at
    most (a CPU over 5 minutes), the pods of earlier rollouts included; a
    memory limit under that peak is told before it is sent
    (`integrations/WeekUse.kt`).
  - Requests and limits of a running pod, where the cluster takes them
    (Kubernetes 1.33 or later, seen from `pods/resize` in its discovery):
    this one pod changes in place, so a process short of memory gets more
    without a restart. The confirmation says that a pod made after it
    starts with what its workload says, and that the container restarts
    when its `resizePolicy` asks for it. A pod keeps its QoS class as it
    runs: the request and the limit of a Guaranteed one are sent together,
    and the line is off, with why, on a pod that has none. It is off too on
    a pod that has ended and on a static one, whose file sets them. Nothing
    can be removed. While the machine has no room or can never have it, the
    pod's conditions say so (`PodResizePending`, `PodResizeInProgress`).
  - Size (PersistentVolumeClaim, first in the list): the storage the claim
    asks for (`spec.resources.requests.storage`), prefilled with it, under
    larger sizes to pick (half as much again, twice, three and five times)
    and what is used of the volume. It only grows: a smaller or equal size is
    refused, compared in bytes (`22G` is more than `20Gi`), and so is a claim
    that is not bound. While the volume has less than the claim asks for, a
    size the storage cannot give is taken back: any size over what the volume
    has is sent, and a cluster too old for it refuses the dry run. The claim's
    StorageClass is read with the page: when it does not set
    `allowVolumeExpansion`, or the claim was bound by hand without one, the
    line says so and stays off; a class that cannot be read leaves the dry
    run to tell. Sent as a JSON merge patch of that one field, as a label is;
    the StorageClass's driver then grows the volume, and the claim's page
    says from what to what until it has. The page of a claim that fills
    opens this form from its bar. When a custom resource sizes the claim (a
    database), the bar opens that object, and the form warns that this claim
    alone would grow. For a claim a StatefulSet made with others, the bar
    offers Grow volumes (below) for them all, and the form has the same
    warning.
  - Label and Annotation (every kind): add, change or remove one, on the
    object itself. Keys under `kubernetes.io/` and `k8s.io/` or a subdomain
    of either (`deployment.kubernetes.io/revision`, `kubernetes.io/hostname`)
    are refused: Kubernetes and its components own them. Those meant for
    people stay editable: the recommended labels (`app.kubernetes.io/name`),
    node roles, Pod Security levels, the default class of a StorageClass or
    an IngressClass, a node's zone and region, and the annotations of the
    ingress controllers, ExternalDNS and the cloud load balancers.
  - Data key (ConfigMap, Secret): the value of one key of `data`, in a field
    of several lines; pick a key of the object, or type a new one to add
    it, or remove one. A Secret's value is decoded for the form and sent
    back in base64 by Lookout. It follows the rule of the Secret's page:
    what is there and what is typed show as dots until Show is tapped, a
    field of dots offers no copy or cut, the keyboard is asked for a
    password (so it keeps and suggests nothing), and the value is kept out
    of the state Android saves of the screen. The request on the
    confirmation shows `••••••••` in place of each value, as any request does for
    a credential told by its name (the way back to a revision, which sends a
    whole pod template, included), and the diff
    says `<hidden>` for a value that stays and `<hidden, new value>` for
    one that changes. The copy of the manifest that `kubectl apply` keeps in
    the `kubectl.kubernetes.io/last-applied-configuration` annotation, which
    holds a Secret's values in clear, reads `<hidden>` too, in the diff and
    on the YAML tab, and the Annotation form does not offer it. A value that is not text (a Secret's bytes, a
    ConfigMap's `binaryData`) is refused, and so is any change to an
    object marked `immutable`.
  - Spec field (custom resources, and every built-in kind outside the core
    group), where All its fields below is not offered, or leaves out a
    credential set in `spec`: one plain field directly under `spec`, with the input its
    schema asks for: a switch for a boolean, a number field for an integer
    (held to the schema's `minimum` and `maximum`), the list of values of
    an `enum`, a text field for any other string (a duration such as
    `interval`, checked against the schema's `pattern`). The schema's
    description is the help under the input (its first paragraph), with
    the default when the field is not set, and a field the schema does not
    require can be removed. The schema is read when the list of edits
    opens, from the OpenAPI v3 document the API server publishes for the
    group (`/openapi/v3/apis/<group>/<version>`), which needs no right on
    CustomResourceDefinitions, or from the CRD itself where that document
    is not served; it is kept for the session. The form offers at most 16
    fields: the ones the object sets first, then switches, choices, numbers
    and text. It leaves out objects, lists and `status` (Edit YAML has
    them), fields the schema marks as set once (a `self == oldSelf` rule, a
    description saying immutable or deprecated), and what an action of the
    page already changes: `suspend` of a Flux object or a CronJob,
    `replicas` and `paused` of a workload. While the schema is read, or
    when it has no such field (a CRD that only preserves unknown fields),
    the line says so and stays off.

  Pod template edits are strategic merge patches that name one container
  and one field; labels, annotations and the size of a claim are JSON merge patches, which custom
  resources take too; a data key and a spec field are the JSON Patch of the
  YAML editor below (a `test` of the version, then one operation on the one
  path). The object is read again right before: an edit whose value is not
  the one the form was filled with any more is refused, and the sheet says
  so in plain words; a status that moved, or a change elsewhere in the
  object, is no conflict. Each body carries the `resourceVersion` of that
  read, so the API server refuses it if the object moves in between: it is
  then read and sent again, three times at most. The page goes on reading the object while a form is open. When the
  value the form was filled with is another one on the cluster, the form
  says so over its button, which waits for Start over (the value as it is
  now) or Keep my change (the diff then shows what it undoes); a change
  elsewhere in the object is no conflict, and a form nobody typed in
  follows the cluster. Remove is for the name it was asked on: another name,
  picked or typed, turns it off. The sheet shows a diff of the object as the dry run returned it
  against the object now, as YAML: only the changed lines, three lines
  around them and the keys above them
  (`spec › template › spec › containers › name: web`), removed lines in the
  error colors and added ones in the OK colors, with a copy button.
  `generation` and `resourceVersion`, which every write moves, are left out
  of it, and a Secret's values stay hidden.
- Any object: All its fields, once the schema of its kind is
  read: the form of a new object (`kube/EditForm.kt`), filled with what the
  object sets; a field that holds its default is not shown, and Any field
  adds it. Each item of a list and each entry of a map is a card that
  can be removed, more are added as on a new object, and an optional field
  left empty is taken out. Only what was changed is checked and sent, by the
  same path as Edit YAML below; the rest stays as the cluster holds it. A
  form nobody typed in follows the cluster, and so does one with changes
  elsewhere; a change of a field being edited holds Review back until Start
  over or Keep my change. Left out: `status`, the name and namespace, the
  labels and annotations Kubernetes writes, credentials, and the fields set
  once (the `selector` of a workload, the `type` of a Secret, the cluster IP
  of a Service, all of a claim but its size, the parameters of a StorageClass,
  the value of a PriorityClass, the pods of a Job), which Any field does not
  offer either. A list whose texts hold a comma, and
  what no control takes, are edited as YAML in their field. An object that
  sets more than 400 values has Edit YAML only.
- A Secret: All its fields and Edit YAML open after the device unlock
  (fingerprint, face or screen lock), each time. Its values show as text, under
  `stringData`, and go back to `data`; what is not text stays in base64. The
  window takes no screenshot, copies are flagged sensitive, what is typed is
  never kept on the device, and the request and the change hide the values.
- Any object: Edit YAML, the whole object in an editor over the
  full screen, custom resources included. The text is the object as read
  without what the API server owns: `status`, and in `metadata`
  `managedFields`, `resourceVersion`, `uid`, `generation`,
  `creationTimestamp`, `selfLink` and the deletion fields; pasted back in,
  they are dropped again. Strings of several lines are literal blocks (`|`),
  so a file in a ConfigMap reads as a file. The editor is monospace with
  line numbers, keys and markers in the second text color, lines do not wrap and the text scrolls sideways under fixed
  numbers, the keyboard is asked for the one it shows for a visible password
  (no suggestions, corrections or learning of what is typed, as in the
  shell), and a line break keeps the indent of the line above, to where
  its key starts under a list item (two spaces deeper under a `key:`). A long text (a CRD of
  thousands of lines) stays quick to type in and scroll: the field
  holds the lines around the screen and around the cursor, 150 each side,
  so text selection and Select all reach that far; scrolling more than 1,500
  lines away from the cursor puts the keyboard away. A row above the keyboard has outdent and indent
  (the lines of the selection), `-`, `:`, both quotes (as a pair around the
  selection), `?`, undo, redo and Review. `?`, and Describe in the text menu
  (with Copy and Paste, or under its overflow), open the same sheet as a tap in the YAML
  tab, for the line of the cursor (or the first line of the selection), in
  the schema of the kind the text names at its root. Over the row of keys,
  once that schema is read, a row of suggestions follows the cursor: on a
  line with no key yet, the fields of the object it is in that the text
  does not set yet (the required ones first, those that start with what is
  typed), and after `key: ` the values the field allows (its enum, or
  `true` and `false`). A tap puts the suggestion in place of what was typed,
  a field that holds an object or a list with its line break and indent,
  the first field of a list item with its dash, at the column of the
  list's other items. The text is parsed on the device as it
  is typed: a syntax error, a character YAML does not allow (a control
  character, pasted), a document that is not an object, or a changed
  `apiVersion`, `kind`, name or namespace is marked on its line with the
  reason, a tap on the reason goes to the line, and Review stays off until
  the text reads and differs from the object. A word or a number without
  quotes is what kubectl makes of it, here and in Create: `yes`, `no`, `on`,
  `off`, `y` and `n` are booleans, `0755` is octal (493), `0x1F` and `1_000`
  are numbers, and so are those of a key, which is their value as text. In
  quotes each is a string, and Lookout writes a string that reads as one of
  them in quotes. Find, in the header, opens the
  same search field as the YAML tab over the text being edited: the marks
  follow what is typed, a step scrolls sideways too when the line is longer
  than the screen, and the cursor and the selection stay where they were.

  Review opens the same confirmation as every write: dry run, diff, exact
  request, screen lock. The request is a `PATCH` that carries only what the
  text changed: a JSON Patch (RFC 6902) worked out on the device from the
  object as read and the object as written, one operation per field that
  differs (`replace`, `add`, `remove` at its JSON Pointer, `/` and `~` in a
  key escaped), an item of a list by its index. Its first operation is a
  `test` of `metadata.resourceVersion` against the version read right
  before, so an object that changed in between is refused whole. `status`
  and the metadata the API server owns are compared on neither side and are
  in no operation. It goes with `fieldValidation=Strict`, so a field the
  kind does not have is refused (as kubectl does) and not dropped. A JSON
  Patch was chosen over a JSON merge patch, which custom resources take
  too: a merge patch sends a list whole to change one item of it and
  cannot set a field to `null`, which it reads as a removal. A strategic
  merge patch is not an option, custom resources do not take it, and a
  server-side apply by the manager `lookout` would only release what that
  manager owned when a field is taken out of the text. The diff is the dry
  run's answer against the object now, in the YAML of the editor.

  An object that changed elsewhere since the editor opened is not a
  conflict (its status, the annotation Argo CD puts on an application for a
  refresh, a label somebody else set): the request takes the newer version
  and holds only what the text changes. Labels, annotations and fields are
  told apart one by one, a list counts as one value. When the text and the
  cluster changed the same value, nothing is sent. When the API server refuses
  the patch as the object moved between the read and the patch, it is read
  and sent again, three times at most (a `test` that fails is answered
  422 without a reason, so Lookout reads the object again to tell a changed
  object from an edit the API server finds invalid). The confirmation says so and
  goes back to the editor, which keeps the text and offers Keep my text (it
  wins on the values both changed, and the next diff shows them) or
  Start over from the object as it is now. An editor nobody typed in follows
  the cluster by itself. Closing an editor with unsent text asks first. A
  text typed and not sent outlives the app: it is kept encrypted on the
  device for a day after it was last typed in, and Edit (or the same Create)
  opens on it, saying when it was typed. The page of an object deleted
  meanwhile offers to copy it. A creation that stopped on the way keeps its
  text too, for the next Create from the same place. Sending it, discarding
  it or removing the cluster deletes it. One that names a kind that may hold a
  credential in clear (a Secret, a VMUser), or whose text or object holds one by
  its name (the variable `DB_PASSWORD`, a parameter, a header, an option of a
  command or a field of chart values named so) or the login of an address, is kept in memory only. In the text
  such a credential is the word `<hidden>`, which keeps its value; in a list it
  names its item (`<hidden, item 2>`, or `<hidden, item 1.2>` for the second of a
  list in the first item of another), so an item moved or copied takes its own
  along, also in a text kept over a newer object. A word is refused where it
  stands for nothing: under another key, under a name that shows its value, in a
  list without its item, in a new
  object, or for a value that was changed meanwhile. The login of an address,
  in an object of any kind, is a word too: `https://<hidden>@git.example.com/web`,
  with its number (`<hidden, login 2>`) in an object that holds several. The rest
  of the address can be changed, and the login goes along; with another host or
  scheme it is refused, and typed again. So are the credentials within a text of
  chart values or a line of a command: `password: <hidden, value 2>`, with the quotes and the comments
  around it as they were, in a file among the values too. The rest of the text is edited in place, and such a word
  goes with its field, under the name it had. A
  Secret is not opened as YAML: the text would show its values. Its keys are
  edited one at a time, with Data key.
- New objects: Create from YAML, one object or several in one text
  (documents separated by `---`), any kind the cluster serves and lists,
  custom resources included. It starts from three places: the Create button
  of the Browse page, the same button on a list of one kind, one namespace
  or what a name finds (`kind:deploy`, `ns:shop`, `kind:cm app`), and the
  action bar of an object's page: Create in this namespace on a Namespace,
  Duplicate on any other object but a Secret. On the page of an object that
  left the cluster while it was shown, Create again takes the place of
  Duplicate: the same text under the object's own name, which the page then
  reads in place. The credentials it held in clear are words in that text,
  which take their values back as it is sent; a Duplicate leaves them to be
  set. It is not offered for an object a controller made, which
  only that controller makes again. Two pages offer what their object is
  kept for, as a text already filled, under what is left to set in it, and
  what to know folded under that; with nothing left to set, the first thing
  to know stands there (`Drafted`, `KindPage.next`): a VolumeSnapshot
  that is ready, New claim from it, and a completed CloudNativePG Backup,
  Recover into a new cluster. Nothing is sent before the text is reviewed
  and confirmed, as any other creation. The new claim has the size, the
  class and the access modes of the one the snapshot was taken from, and at
  least the size of the snapshot (`VolumeSnapshots.claim`). The new Cluster
  (`CloudNativePgRecovery`) has the image, the size, the settings and the
  place of the old one, the database and the user of its app, and starts
  from the backup: from the VolumeSnapshots it is made of, from the archive
  of its plugin, or by its name for one the operator wrote itself, which
  CloudNativePG refuses since 1.32. It has no backup section: two clusters that
  archive to one place mix their WAL. Both take a name of their own
  (`-restored`, `-recovered`), or the old name once nothing holds it any more. Where the start names no
  kind, a sheet asks for it (`CreateKindSheet`): the kind searched or those
  of the first objects found, then the kinds opened most, the usual ones
  and the others by name, only those the server takes new objects of. Its
  field finds a kind by a part of its name, a short name or its group, and
  Create from YAML under the list opens an empty text; a kind the cluster
  does not serve (`kind:cert`) opens the sheet too, with that word in its
  field; a text left there
  before opens at once. A new object of any kind whose schema can be read opens as a
  form (`kube/CreateForm.kt`), made from that schema alone: a field for each
  value its skeleton leaves to fill, under its name in the manifest
  (`image`, `backendRefs.port`), empty with its default or its type in gray,
  then the optional ones its kind puts forward, and the namespace when the
  screen names none, typed or picked from those of the cluster. Any other
  field of the schema is added to it (`kube/FormFields.kt`), by one of a few
  shortcuts or by its name under Any field. An item of a list comes with the
  fields it requires and takes more of its own, an entry of a map with its
  key; several of one kind fold under a title with their count. The type
  gives the control: two or three choices are buttons, more a menu, a list
  of texts goes on one line with commas (`""` is an empty one, the core
  group of `apiGroups`), and what no control takes (a map of
  maps, free JSON) is typed as YAML in its own field. A tap on the name
  opens what the schema says of it.
  What a kind has beyond its schema is its `FormCustom`
  (`kube/FormCustoms.kt`), each part optional: the fields shown from the
  start (`replicas`, the `app` a Service selects, the storage class of a
  claim, the first rule of a role), its shortcuts (`env`, `ports`, `resources`, the probes, a volume
  from a claim, a ConfigMap or a Secret and `args` on a workload, for the
  first container the form still has; any other
  kind offers its first optional fields), and another control for a field
  (the values of a ConfigMap take several lines). The schemas of built-in
  kinds leave out the values some fields take (`protocol`,
  `imagePullPolicy`): the same file lists them. The name typed is also the
  `app` label, the selector and the container's name of a workload.
  A field that names an object of the cluster lists those it may name
  (`kube/FormNames.kt`): what a pod reads (a claim, a ConfigMap, a Secret),
  its service account and classes, the Service of an Ingress, the target of
  an autoscaler, the role of a binding and the ServiceAccount it is given to,
  the Gateway and the Services of a route, the issuer of a
  Certificate, the project of an Argo CD Application. They are those of the
  namespace of the new object, or of any where the reference may cross:
  picking one then fills the fields beside it (`namespace`, `kind`). The
  names come from the index of Search, or are read by name when the field
  shows. Any other text can be typed, and nothing is offered when the list
  cannot be read. The rules of a role offer the verbs, the resources and
  the API groups the cluster serves, one after the other on the same line
  (`kube/FormWords.kt`): a resource adds its group beside it. The port of a backend, by name or by number, is offered
  from the Service named beside it; one of the two is enough.
  Each field is checked while it is typed (`kube/FormChecks.kt`): against
  the bounds, length, pattern and format of the schema, and against the rules
  the API server keeps in code (names, labels, ports, quantities). What only
  the cluster knows (a quota, a webhook, a name taken) is left to the dry
  run. Review puts the cursor on the first field missing or wrong; then
  comes the same confirmation as for a text. Edit as YAML goes
  on in the editor with what was typed, and does not come back: a text that
  is no value of its field goes as it is, a value whose key is missing goes
  under `<key>`, and the next Create from the same place opens on that text. What is typed in the form
  itself is not kept once it is closed, which asks first. The form of a kind
  that may hold a credential (a Secret) stays out of screenshots, and what is
  typed in it is not saved with the state of the screen. A kind whose schema
  cannot be read opens as YAML.
  A skeleton is built from the kind's OpenAPI schema, read when the
  creation opens (`/openapi/v3/apis/<group>/<version>`, the
  CustomResourceDefinition where that is not served) and kept until the
  cluster's cache is cleared: the fields the schema requires, all the way
  down. A required object holds its required fields, a required list (or
  one that must hold an item) one item built the same way, and a value its
  default, else nothing: the key is written with an empty value, and a
  hint drawn in gray after `key: ` says what goes there (`<image>`, or the
  values it may take, `Exact | ImplementationSpecific | Prefix`). A hint is
  not in the text: it is not copied, found, undone or sent. Typing a value
  hides it, deleting the value back shows it again, and a tap anywhere on
  its line puts the cursor after `key: `. Where a schema says a field is
  exactly one, or at least one, of several, the first is written and a
  comment names them all; a value with a default that may take a few
  values names them in a comment beside it. A default list or object of an
  optional field (an HTTPRoute's rule matching `/`) is written too, and a
  comment over `spec` names its optional fields. Where the API server's
  validation needs more than the schema says, Lookout adds it: a
  container's image, a workload's pod template with an `app` label its
  selector matches (one value to fill in both), `restartPolicy: Never` in a
  Job's pods, a Service's port, an Ingress rule with a path and a backend
  Service, a claim's access mode and size, an HTTPRoute's (or GRPCRoute's)
  parent Gateway and backend with its port. While a value with a hint is
  empty, a gray line names its line ("fill the values shown in gray, then
  Review"); Review stays on, and a tap on it with one left sends nothing:
  it shows that line as the problem, in red ("`image` needs a value"), and
  puts the cursor on it. A value that holds `<` is a value like any other.
  When the schema cannot be read (an API server that
  serves neither document, access refused), the skeleton
  is the kind and an empty name, and a gray line over the text says so. A
  duplicate is the object without what the API
  server and its controllers wrote: the fields Edit YAML leaves out, its
  owners, the `kubectl apply` copy and the annotations of the deployment,
  volume and binding controllers, a Service's cluster IPs and node ports (a
  headless one stays headless), a claim's `volumeName`, a pod's node and the
  hash labels of its workload, a Job's generated selector and labels (unless
  `manualSelector`); it is named `<name>-copy`, or keeps its `generateName`
  for the API server to make a new name. The text opens in the YAML editor of Edit YAML, find
  included, and is read as it is typed: each document must be an object
  with `apiVersion`, `kind` and a name (or `generateName`), of a kind the
  cluster serves in that group (Lookout's own kinds, then API discovery),
  and not the same kind, namespace and name as an earlier document; the
  first that is not is pointed at by its line. A `kind: List`, what `kubectl
  get -o yaml` prints for several objects, counts as a document for each of
  its items. A namespaced object without
  a namespace goes to the one of the screen it was started from, else
  `default`, and its body says so; a namespace written on a kind of the
  whole cluster is dropped, as kubectl does. Fields the API server owns are
  dropped, as in Edit YAML.

  Review opens one confirmation for all documents. Each is a `POST` to the
  collection of its kind, in the version its `apiVersion` names (`POST
  /apis/apps/v1/namespaces/shop/deployments`), with the object as JSON and
  `fieldValidation=Strict`, as kubectl creates. Every document is checked
  with a server-side dry run first, one after the other, each with its line
  (accepted, or refused in the API server's words) and its request, a long
  body folded under it; the button stays off until all of them pass. An only
  document is named by the title of the sheet and has no line of its own
  before the API server's answer. For a Pod or a workload whose labels a Service of its namespace
  selects while other pods run behind that Service, as a duplicate has those of
  its original, the check names the Service in amber: the new pods get a share
  of its traffic. One screen lock, then the requests go in the order of the
  text, each with its result: created (with the name the API server gave,
  and Open), failed with the API server's words, or not sent. The first
  that fails stops the rest, and nothing created is deleted again: the
  sheet says how many were created and which document failed, and Back to
  the text returns to the editor, the created documents still in it. Once
  something was sent the sheet closes with its button only. Lookout
  creates, it does not apply: an object that exists already is refused
  (AlreadyExists) and left as it is. All dry runs come before any request,
  so a document that needs an earlier one to exist fails its dry run:
  create that one first. Only what goes in a namespace the text creates
  before it may wait (a whole app pasted with its Namespace): it says so,
  and once the namespace is there all of it is checked before any of it is
  sent; one refused leaves the namespace and sends nothing more. One refused
  for an object not found there (the ServiceAccount of a Pod) is checked
  again at its turn, once those before it are created. A Secret can be
  created; the request on the confirmation shows `••••••••` in place of
  each value of `data` and `stringData`, and `<hidden>` for the
  `kubectl apply` copy. Nothing is created on Talos.
- Argo CD, on the app's page: Refresh and Hard refresh (the
  `argocd.argoproj.io/refresh` annotation), Sync (the `operation` the Argo CD
  server writes, with Prune, Dry run, Only out-of-sync and Force as options),
  Terminate while an operation runs, and Roll back to an entry of the
  history: the `operation` that `argocd app rollback` has the server write
  (that entry's revision and source, or each of them for an app with several
  sources, applied without hooks, with the app's own sync options; Prune and
  Dry run as options). With Prune, the check of a Sync names in amber the
  objects it deletes, those of the app's last comparison that are no longer in
  the source, claims and namespaces first; so does Turn auto-sync on when the
  settings of the app prune. It is refused with the reason while auto-sync is on
  (an `automated` block without Argo CD 3's `enabled: false`), which would
  undo it, while an operation runs, and for an entry that kept no source.
  The app's Overview shows its "auto-sync" pill on the same rule. Approve
  prune and Approve deletion are offered while Argo CD waits for them
  (`Prune=confirm`, `Delete=confirm`): the
  `argocd.argoproj.io/deletion-approved` annotation, dated from the start of
  the sync or of the deletion, which Argo CD takes, so that it approves
  nothing that starts later. Both are in the error color, as a delete is.
  The check names what goes: what the last comparison of the app found left
  over, and what the sync says it asks for when that list lacks it. A sync
  deletes by the revision and the source it started with, so the check says
  when that comparison is of others. It also says when an ApplicationSet made
  the app, as it may remove the annotation. An app being deleted has no Sync,
  which Argo CD refuses. Turn
  auto-sync off is offered beside that reason and in the actions of the page,
  while no operation runs (it would go on). Its settings are kept: where the
  cluster's Argo CD knows `enabled` (3.1; the API server is asked with a dry
  run), the block stays and says `enabled: false`; else it moves to the
  `lookout.nerds.casa/auto-sync` annotation. The time goes to
  `lookout.nerds.casa/auto-sync-off-at`, except on an app an ApplicationSet
  made, and both go when it is turned on again. The pill then says "auto-sync
  off", and Turn auto-sync on puts the block back: with self-heal in it, its
  check names the objects that differ and are set back. What Git holds of the
  Application may undo either, which the sheet says as for any such change. An
  ApplicationSet that made the app may too, which the sheet says; it also owns
  the annotations, so the change is refused where the block would have to move.
- Flux Kustomizations, HelmReleases, sources, ImageRepositories and
  ImageUpdateAutomations: Reconcile (the
  `reconcile.fluxcd.io/requestedAt` annotation, with `forceAt` for a forced
  HelmRelease upgrade), Suspend and Resume, whose sheet says what starts again:
  what was changed by hand meanwhile is undone, or a newer tag may be deployed.
  "Fetch the source first", on
  unless the person turns it off, asks the same of the source before (of
  the repository, then of the chart for a HelmRelease) and waits for each
  30 s at most, looking every second, again after a look that got no answer:
  without it Flux applies again what it fetched last. A
  source that is suspended, fails or takes longer stops it there and says
  why. A HelmRelease Flux gave up on (`Stalled`) has Retry in place of Reconcile,
  with `resetAt`, which clears the failures it counted. A HelmRepository of
  type `oci` has no action: it is an address. The page then says
  "Reconciling…" until Flux has written that mark in
  `status.lastHandledReconcileAt`, and how it ended: "Ready at
  main@4be1a7f", "Fetched main@4be1a7f", the failure in red, or that Flux
  has not taken it after two minutes.
- Crossplane composites and managed resources, of any kind: Pause and Resume
  (the `crossplane.io/paused` annotation). A pause holds back a delete too:
  Resume of an object being deleted is red, and its check says what goes
  outside the cluster as soon as it is resumed.
- ScaledObjects and ScaledJobs of KEDA: Pause and Resume (the
  `autoscaling.keda.sh/paused` annotation; Resume removes `paused-replicas` too,
  as either is a pause). The sheet of a pause says that the workload keeps its
  replicas, and that it may have none when no trigger is active. That of the
  Resume of a ScaledJob says in red that a change made while it was paused
  deletes the Jobs started before it, unless its rollout is `gradual`.
- Rollouts of Argo Rollouts, as `kubectl argo rollouts` writes them: Promote
  one that waits, which ends its pause (`status.pauseConditions`) and names the
  step that comes next, or skips all the steps left (`status.promoteFull`), as it
  does for a blue-green switch that comes by itself after a delay, which the end
  of its pause would only start again; Abort an update and Retry one that was
  aborted (`status.abort`); Pause and Resume (`spec.paused`). A promotion is refused when the version, the step or
  the pause is not the one its page showed, an abort or a retry when the version
  is not. One paused in its spec offers Resume only: the update of a canary
  stands still until then. The sheet of a pause says what it does not hold for
  each strategy. Restart (`spec.restartAt`, the time of the API server) has the
  controller evict the pods made before, as many at once as `maxUnavailable` allows and one at least: the
  sheet gives that number, and says so when it may be all of them, or none
  because too few are ready. It is not offered again before it is over.
- cert-manager Certificates: Renew, as `cmctl renew` (an `Issuing` condition
  on the status). When the last try failed, the sheet says to mend its cause
  first. The page then says "Issuing…" until `status.revision` changes or a
  new failure is written, which it shows in red.
- ExternalSecrets of External Secrets: Refresh, which reads their values from
  the store again (the `force-sync` annotation, as its documentation does with
  kubectl). The page then says "Reading its values…" until
  `status.refreshTime` changes. A refresh that fails as the last one did leaves
  the object as it was: after two minutes the page says that it is still not
  synced. One made once, or with no interval, has no Refresh once it has its
  values, as External Secrets would read nothing.
- Velero Schedules: Back up now, a Backup made from the schedule's
  template, labelled with `velero.io/schedule-name` and named after the
  second it was asked for, as `velero backup create --from-schedule` and a
  scheduled run make it (the schedule's next run does not move); Pause and
  Unpause (`spec.paused`, as `velero schedule pause`). Unpaused after a run it
  missed, Velero makes one backup at once, and the sheet says so.
- Velero Backups: Restore, of a backup that completed or partly failed: a
  Restore into the namespaces it was taken from, as `velero restore create
  --from-backup` (what exists there already is kept as it is; another
  namespace needs the velero command line). Of a backup that names several
  namespaces, the person picks one, or `*` for all: nothing is picked nor
  checked before (`ModuleWrite.asks`). Any other backup is restored whole
  there, and in part from its Contents: a namespace picked in the chips cuts
  the list to it, and is put back whole (`--include-namespaces`) or one kind
  at a time (`--include-resources`), then the page of the Restore opens.
  Velero filters by no name, so the others of that kind come back too where
  they are missing. A claim, a volume, a pod or a VolumeSnapshot is offered
  with its namespace only (`VeleroWrites.standsAlone`): alone, it could come
  back without its files. Delete, in the menu, creates a DeleteBackupRequest labelled with
  the backup's name and uid, as `velero backup delete` does: Velero then
  removes the backup's files and snapshots with it. A plain delete of the
  object is not offered: Velero would sync it back from the storage
  location, or leave its files behind.
- Velero's files, read as the velero command line reads them (`velero
  backup logs`, `velero restore logs`, `velero backup describe --details`):
  Logs on a Backup or a Restore that ran (the first button there), Errors
  and warnings on one that reports some (Velero's own, the cluster's and
  each namespace's, from BackupResults or RestoreResults), and Contents on
  a Backup that completed or partly failed (what it holds by kind then
  namespace, with the names, a filter over kinds, namespaces and names,
  and its volumes from BackupVolumeInfos: method, result, snapshot). The
  line under a partly failed one's headline points to them. Each is a
  DownloadRequest (`<owner>-<uuid>`, as the command line names it): a
  write, so it has the dry run, the request shown and the unlock. Velero
  signs a link to the gzipped file in its storage location; the link is
  asked of the store from the device first, then, when its host is a
  Service of the cluster (`<service>.<namespace>.svc`), through the API
  server's service proxy with the signed query as it is, then over a
  port-forward to a ready pod behind that Service with the Host the link
  was signed for. A store that signs the Host header (S3's SigV4: MinIO,
  SeaweedFS, AWS) refuses the proxy, which sends another host: on a kind
  cluster with SeaweedFS it answered SignatureDoesNotMatch, and the
  port-forward read the file. A store reachable by none of them is named
  ("The backup store at minio.velero.svc:9000 is not reachable from this
  device"), with the command. A request still valid that someone else made
  (the command line's) is used as it is and left to Velero; one Lookout
  made is deleted once its file is read or failed to be, rather than left
  for Velero to delete when its link expires 10 min later. A file read is
  kept in memory for 10 min and shown again without a new request. A log
  past 16 MiB keeps its end, and says so. On a cluster set read-only the
  same buttons show the velero command that reads the file, and nothing is
  created.
- Kopiur, as its kubectl plugin changes it: Back up now on a
  SnapshotPolicy and on a SnapshotSchedule that names one policy (a
  Snapshot that names the policy, labelled as made by hand and named
  `<policy>-manual-<time>`, as `kubectl kopiur snapshot now`; the schedule
  runs as planned); Suspend and Resume on a SnapshotSchedule
  (`spec.schedule.suspend`), a SnapshotPolicy, a Repository, a
  ClusterRepository and both replications (`spec.suspend`), as `kubectl
  kopiur suspend` (a schedule or a replication that missed a run makes one as
  soon as it is resumed, and the sheet says so); Run now on a Maintenance (quick, or full with its
  switch) and on a replication, through the `run-requested` annotation
  stamped with the time of the ask (and `run-mode`), as `kubectl kopiur
  maintenance run` and `replication run`; Restore on a Snapshot that
  succeeded and saved one claim of its namespace: a Restore
  (`restore-<snapshot>-<time>`) into a new claim
  `<claim>-restored-<time>`, of the size, access modes and storage class
  of the claim it was taken from (read when the dry run is made), as
  `kubectl kopiur restore --from-snapshot --create-pvc`; nothing that
  exists is written over, and the new claim stays when the Restore is
  deleted. When that claim is gone the sheet turns to making it again under
  its own name, with a size to pick (from half as much again as the snapshot
  holds; none is picked when it does not tell), an access mode
  (ReadWriteOnce first) and a StorageClass, the default one first. A restore in place or of some paths only is left to the plugin.
  Delete on a Snapshot is the plain delete, which Kopiur's finalizer turns
  into the deletion of the kopia snapshot unless its `deletionPolicy` is
  Retain or Orphan; the sheet says so. The files in a snapshot are not
  read: Kopiur serves them only through a session pod the plugin starts
  and execs into, with the repository's credentials, which is no request
  the API answers. Its logs are the mover Job's, linked from the snapshot
  or restore while the Job is kept, and the tail Kopiur keeps in its
  status after that.
- Helm releases take no write: a rollback, an uninstall or an upgrade runs
  hooks and rewrites release records in ways only Helm does safely. Use
  `helm`, or the Flux HelmRelease when there is one.
- CloudNativePG Clusters: Restart, as `kubectl cnpg restart` (its sheet says
  that the primary waits to be switched under `primaryUpdateStrategy:
  supervised`), and Switch
  primary to a chosen replica that is ready to take over (healthy, not fenced
  and not diverged, checked again as it is sent), as `kubectl cnpg promote`, marked as
  risky; its sheet says how far the chosen replica is behind once it is more
  than the traffic of the moment, or that it does not stream or cannot be
  read. Lift fence, on one with fenced instances, removes the annotation that
  stops PostgreSQL on them, as `kubectl cnpg fencing off` does for all of
  them; it is refused when others are fenced than the page showed, and it
  leaves the fence the operator put on a replica that diverged. Back up now creates a Backup as `kubectl cnpg backup` does, with the
  method, the plugin and the target of the ScheduledBackup that ran last; of a
  cluster without one, with the plugin that archives its WAL, its volume
  snapshots or its object store, whichever it is set for. Grow volumes gives the volumes of every instance more room
  (`spec.storage.size`, or `spec.walStorage.size` where the WAL has its own):
  1.5, 2, 3 or 5 times the size, any other one by editing the field. It is
  refused when the Cluster leaves the volumes in use as they are, and when the
  StorageClass of the primary's claim does not allow expansion. A
  ScheduledBackup is suspended or resumed (`spec.suspend`); resumed after a run
  it missed, it makes one backup at once, and the sheet says so.
- Alertmanager: Silence, from an alert (a matcher per label) or from a group
  (a matcher per label its alerts share), without the labels that change
  when a pod is made again: its `uid`, its address, the pod of the exporter.
  An `instance` that is no address of a scrape stays: the site a blackbox or
  SNMP exporter probes.
  For an alert about a pod of a workload, "This pod" or "Any pod of cart"
  (a regular expression of the names its controller gives, so those that
  replace it are covered too). The choice is not there when that expression
  would take a pod of another workload of the namespace, nor for a workload
  whose pods have names it cannot tell apart (a CloudNativePG cluster). A matcher can be removed or turned
  into a regular expression, which starts as the escaped value and can then
  be typed over. It lasts 1 h, 4 h, 24 h or a typed duration (`90m`, `2h30m`,
  `3d`), starts with a comment that names the alert, and is created by
  `alice (lookout)`, the user the API server takes the credentials for, not
  the one they act as
  (`lookout` alone before Kubernetes 1.28, which does not say). On a silence
  of an alert's page or in the bar of a silence's own page, Longer moves its
  end 1 h, 4 h or 24 h further (the same silence, sent with its id) and
  Expire ends it; one that is over has Silence again, the same sheet filled
  from it. All go through the API server's service proxy
  to Alertmanager's API v2 (`POST /api/v2/silences`,
  `DELETE /api/v2/silence/{id}`), which vmalertmanager serves too.

Each one names its target, shows the exact request, is checked with a
server-side dry run, needs the device's screen lock or a fingerprint, and
carries the field manager `lookout`. A device without a screen lock cannot
write. Every change (a write, a silence, a drain, a call to a Talos
machine), every shell and every port-forward is sent only with the proof
the unlock hands over, taken once and within a minute of the prompt: the
data layer refuses one without it, so the unlock is not left to each sheet.
A change made of several requests (a drain, a drain before a reboot, the
objects of one YAML text) takes one unlock; going on after Stop asks again. While a confirmation's
request is out, its sheet closes with its button only, not with a swipe.
What the API server warns of as it checks a change (its `Warning` headers,
which `kubectl` prints) is said in amber, in the block of its object when
several are created: a deprecated version, a policy or a webhook set to warn,
what Pod Security would refuse of the pods. Pod Security repeats its warning
with every change of a workload: it is told on a creation and an edit of the
YAML, which may give the pods other rights.

A write or its dry run that cannot reach the server, or whose credentials
are refused, says so in the same plain sentence a read would; what the API
server refuses (a conflict, an invalid object, a webhook) keeps its words.
A write on an object with an Admission tab, from its page or its machine's,
says above its check line which of those checks catch it ("Through
admission"), by the request its dry run gave, else by what the action is
(a delete, a scale, a status for a renewal or a promotion, else an update;
nothing for a write that makes another object, a Job, a backup, a restore,
a copy, an autoscaler's range). While none is down they are named on one
quiet line. A webhook down is a row in a block, red when the write fails
for it, amber when it goes through unchecked, the others named under it as
"Checked by" (they answer) and "May be checked by" (their Service could not
be told, or they only may apply). A restart, a scale up (from 0 too), a
rollback, a rollout resumed or a YAML edit that raises the replicas or
changes the pod template also lists the webhooks down that turn its
new pods away, in red: none is created.
Everything else is read-only.

An object that Argo CD manages (its tracking annotation or instance label)
or that Flux manages (the `kustomize.toolkit.fluxcd.io/name` or
`helm.toolkit.fluxcd.io/name` label) says so at the top of its page, and the
confirmation sheet of a change to it warns that the change may be undone.
That banner opens the owner on a tap (a chevron at its end): the app's
page, the Flux object's page, or the list of apps while the app is not read
yet. An object only Helm installed names its release there the same way.
For Argo CD the banner follows the app's sync policy: live edits get
reverted with self-heal on, show as drift until the next sync with
auto-sync alone, and until someone syncs without auto-sync (or with
`automated.enabled: false`). For Flux it follows the spec of the
Kustomization or HelmRelease the labels name (read with the page): a
Kustomization applies its source again at each reconcile, so live edits get
reverted then, every `spec.interval`; a HelmRelease does the same only with
`spec.driftDetection.mode: enabled`, shows them as drift until the next
upgrade with `warn`, and otherwise keeps them until the next upgrade; while
either is suspended, live edits it would revert stay until it resumes. The
object's own marks, in a label or an annotation of the live object, come
first: with `helm.toolkit.fluxcd.io/driftDetection: disabled` its
HelmRelease keeps live edits until the next upgrade, and with
`kustomize.toolkit.fluxcd.io/reconcile: disabled` or
`kustomize.toolkit.fluxcd.io/ssa: Ignore` its Kustomization leaves it as it
is, so live edits stay. When the owner cannot
be read, the banner names it only.

Alertmanager has no dry run, and the silence sheet says so. In its place it
shows how many of the alerts firing now the matchers cover, counted on the
device from the alert list (regular expressions as Alertmanager reads them,
in RE2's syntax). The silence starts when
the sheet opened, so the request on screen is the request sent.

A pod or workload page also opens a shell in a running container or
sidecar, from the Shell button or a container's row, over the API server's exec
WebSocket. The button starts on the container the pod names in
`kubectl.kubernetes.io/default-container`, else on the first of its spec, as
`kubectl exec` does, passing over one that does not run. The connect sheet
names the target, shows the exact argv, and
checks what it can without running anything: the right to `create pods/exec`
and the container's state. There is no dry run, and no manifest knows what a
command changes. The sheet says so, and that more than 10 minutes away from
Lookout ends a terminal with what runs in it.

The shell opens as a terminal (`sh`, `bash`, or a command of your choosing,
with a TTY): the shell keeps its state, and full-screen programs such as `vi`,
`top` and `less` work. A row of keys sits on top of the keyboard: Esc, Tab, a
sticky Ctrl, the arrows (they repeat while held), `|`, `/`, `-`, `~` (a long
press gives Shift+Tab, `&`, `\`, `_` and a backtick) and Paste, which reads
the clipboard at that tap only and leaves out what a screen does not show
(control characters but for tabs and line breaks, marks that turn the
direction of a text). A screen reader hears whether Ctrl is armed, and
has the long press of a key as an action named after what it sends. A long press on the text selects it, Copy all
takes the scrollback (the last 1000 lines) and the screen, and A- and A+ set
the text size, which is kept. The terminal's size follows the keyboard and the
rotation. When a session ends or drops, the scrollback stays, a line says how
it ended, and Reconnect opens a new shell under it. An open session, or a
line that runs, stays connected while you look at another app, to copy a
command for instance: a foreground service holds it, with a notification
that names the pod or the machine (not with the app lock on) and comes back
to it on a tap, until the 10 min below are over. Lookout does not ask for the
right to show it; without that right the shell is held the same. Leaving the screen ends
the shell as closing a terminal window would: Ctrl-C, then Ctrl-D, then the
connection closes. A program that takes neither key, an editor for one, stays
in the container. The terminal emulator is ConnectBot's termlib, on libvterm.

Line by line is the other mode: every line typed runs as a command of its own
(`sh -c <line>`) with no terminal, so `cd` and variables do not carry over
(several lines pasted in show as such, and run as one command),
and Stop closes the connection without signalling the command, which may run
on in the container.

When the image lacks the shell or the command asked for (the runtime answers
"executable file not found", or the command ends at once with 126 or 127),
the screen says so and offers plain `sh`, unless that is what was missing.
Then, and as the second choice before, it offers a
debug container: an ephemeral container added to the pod through
`pods/ephemeralcontainers`, next to the container and sharing its processes.
It runs `busybox:stable` (the image can be changed on the sheet and is
remembered per cluster) as `sleep 3600`, as user 65534 with no privilege
escalation, no capabilities and the runtime's seccomp profile, which passes
the `restricted` Pod Security Standard. The sheet shows the exact request,
checks it with a server-side dry run, so a refusal by RBAC or admission shows
in the API server's words before anything is added, then asks for the screen
lock. One that does not run is told why and can be waited for again: a second
one is added for another image only. Kubernetes cannot remove an ephemeral container: it stops after 1 hour
and stays listed until the pod is replaced. One that still runs is used again
instead of adding another, and the connect sheet offers it next to the pod's
containers ("debug wf2b1"), so its shell opens with one unlock. As it does not run as root, it sees the other
container's processes but not all of their files.

A debug container is also there when the image has a shell, from three
places: Debug container in the menu of a Pod's page (it asks next to which
running container or sidecar when the pod runs more than one), Debug
container on a running container's unfolded row, next to Open a shell, and
Add a debug container in the menu of a pod's shell screen. When one already
runs in the pod, the page's action and the rows read Open the debug
container and open it again with one unlock. In a pod on a node none of whose
containers runs, the debug container goes next to none, and the action leaves
the menu for the bar when they crash or their image cannot be pulled:
it shares the pod's network, to test a name or a port from, and no processes.
Adding one is a change: a
read-only cluster and the demo cluster refuse it.

A Talos machine's page opens a debug shell on the machine, from Debug shell
in its bar, as `talosctl debug` does: a container the Talos API runs
(`machine.DebugService/ContainerRun`) in Talos's own containerd, the one that
runs before and without Kubernetes, so it needs no pod and works with
Kubernetes down. The sheet names the machine, says what the shell can reach
and shows both calls field by field as they are sent; the Talos API has no
dry run. What goes beyond one line of consequence (the namespaces a profile
runs in, where the image is kept, the role it takes) is under a folded
Details row. Two profiles, as the API names them, each a chip under its
own words:

- `PRIVILEGED` ("Privileged container"): a container with every
  capability and every device, in the machine's network, process and IPC
  namespaces, with the machine's files under `/host`. The tools are those
  of the image: `busybox:stable` running `sh` unless changed.
- `HOST_NS` ("Host root"): a shell on the machine's own root, in its
  mount namespace, so the machine's programs run at their own paths and a
  mount made there is the machine's. The tools come from `/nix` of the image only, so it has to
  be a Nix image (`docker.io/nixos/nix:latest` unless changed, unpacked
  under `/var`); with no argument it runs the bash of the image's Nix
  profile.

The image and the arguments can be changed on the sheet; the image is
remembered per cluster and profile once a machine has pulled it. After the
screen lock the machine pulls the image (`machine.ImageService/Pull`), with
the layers and bytes shown as they come, and the shell opens as a terminal
(there is no line mode, and one output stream: stderr comes with the rest).
The terminal's size follows the screen, and the session ends with the
container's exit code. Leaving the screen ends the call, on which the
machine closes the container's stdin, kills what still runs and removes the
container; nothing is left to delete. The image stays in the machine's
memory, where that containerd keeps its images, until a restart. All of it
takes a talosconfig with the `os:admin` role: a refusal says so. A machine
that cannot pull the image, or cannot run the container, answers in its own
words, which the sheet or the terminal shows. A read-only cluster refuses
the pull and the run, and the action is dimmed with the reason.

A Talos machine also takes these changes through the Talos API, each on a
sheet that names the machine, says what the call does and shows it field by
field as it is sent. The Talos API has no dry run, and the sheet says so;
the screen lock comes before every call, a read-only cluster refuses them
and dims their buttons, and a refusal for the talosconfig's role names the
roles that may ask (`os:admin`, `os:operator`). The sheet closes on the
machine's answer, which the page then tells; it stays for a refusal, a drain
that left pods, or a call without an answer.

- **Restart** on a service row of the machine's page
  (`machine.MachineService/ServiceRestart`, `talosctl service <id> restart`).
  The machine decides which services take it: Talos 1.14 restarts `kubelet`
  and answers that `etcd` and `machined` do not support a restart through
  the API, and those words are shown.
- **Reboot** in the machine's bar (`machine.MachineService/Reboot`, mode
  `DEFAULT`, `talosctl reboot`). When the machine is a Kubernetes node that
  is Ready, "Drain the node first" is offered and on: the sheet then holds
  the drain's plan and dry run, the drain runs after the screen lock as from
  Drain, and the reboot is sent only once every pod to evict is gone.
  A drain that is stopped, or left with pods held or failed, sends no
  reboot. When an upgrade is staged on the machine, the sheet says in amber
  that this reboot installs it, with its version.
- **Hand off leadership** in the bar of the etcd screen
  (`machine.MachineService/EtcdForfeitLeadership`, `talosctl etcd
  forfeit-leadership`), sent to the leader's machine; the answer names the
  new leader. Dimmed, with the reason, when etcd has one voting member or no
  known leader.
- **Defragment** on a member of the etcd screen
  (`machine.MachineService/EtcdDefragment`, `talosctl etcd defrag`), offered
  when it gives space back or under the `NOSPACE` alarm. The member answers
  nothing until its database is written again, nor does the API server of
  its machine, though it goes on voting, and the call waits for that without
  a timeout. etcd is read as the sheet opens and again right before the
  call. It is refused when fewer than a quorum of other members are left to
  answer and one can be brought back, except under `NOSPACE`, when etcd takes
  no write anyway. The sheet says in amber when the member is the only one,
  when one other is left to answer, when another one does not, or when it
  leads. etcd goes on when the connection is lost: the sheet then says that
  the member may be at it still, and does not offer to send it again.
- **Disarm alarm** in the bar of the etcd screen
  (`machine.MachineService/EtcdAlarmDisarm`, `talosctl etcd alarm disarm`),
  under `NOSPACE` alone: Talos clears every alarm at once, and `CORRUPT` tells
  of a member whose data differs, which clearing would hide. The alarms are
  read again right before the call, from their list and from what each member
  repeats of it in its status, and the call is refused when another one was
  raised since, or when none is told any more. The sheet names the members
  still to defragment (100 MiB or more to give back, whatever share that is)
  and those that did not answer.

Once the machine took the call, what shows it is read again at once, on
every screen: its row in Machines, its page and its System tab, and etcd
(members, alarms, the etcd screen, the tile on Now) after a restart of
`etcd`, a reboot or a leadership handed over. Then the machine is followed:
read every 3 s, with what shows it, until the restarted service runs again
without a failing health check (2 min at most), or until the rebooted
machine went away and answers again with every service settled and its Node
Ready (10 min at most, the node and pod lists read once more at the end). The action bar of the
machine's page tells how that ended ("cp-3 is back after 2 min"), in amber when
its node is still cordoned, with Uncordon in the bar beside it, when
the machine or the service has not settled in that time, or when a machine told
to reboot answered all along. A reboot is followed after the person leaves
the page or the app too, by the service that holds a drain: its notification
says "Rebooting cp-3" until the machine is back, and one more says how it
ended, in the words of the page, unless that page is on screen. A tap on that
one opens the page of the machine. The end of a debug
shell has the machine's reads made again too. On the Kubernetes side, a
cordon, an edit or a delete of a node, an eviction, a deleted pod or node
shell has the node and pod lists that Machines, a machine's page and Now
share read again a second later.

Every change goes to the machine its page names. The Talos API sends a call
that names no machine to the endpoint's own, so a machine whose Node gives no
address (`InternalIP`, else `ExternalIP`) has no Talos part on its page, which
says why. Right before a change, a debug shell and the drain ahead of a
reboot, the machine at that address is asked for its name: when it answers
with another one, nothing is sent and the sheet names both.

Before a reboot of a machine that may hold an etcd member (every machine
but a known worker), and before a restart of `etcd`, the sheet reads etcd's
members and asks each one for its status, 4 s at most per member, then
counts what would be left: a member is healthy when it answers, follows a
leader and reports no error. The call is refused, with the count and the
members to bring back first, when it would leave fewer healthy voting
members than quorum (one of two healthy of three, either of two), when
etcd cannot be read, and when none of its members can be told to be the
machine's own (by the id its etcd gives, its address or its name). It warns when quorum is kept with nothing to spare
(one of three healthy). When the machine holds etcd's only member, the
button stays off until "The whole cluster goes down until this machine is
back; do it anyway" is ticked. A member that is already unhealthy takes
nothing away and is not held back. etcd is counted again right before the
call, after a drain.

A machine's page opens a shell on the node itself, from Node shell in its bar,
as `kubectl debug node/<name>` does: a pod named
`lookout-node-<node>-<5 random characters>` (at most 63 characters) pinned to
the node with `nodeName`, in the node's process, network and IPC namespaces
(`hostPID`, `hostNetwork`, `hostIPC`), with one privileged container that
mounts the node's root at `/host` and runs `sleep 3600`. It tolerates every
taint (one toleration with `operator: Exists`), is never restarted, ends after
an hour whether or not it started (`activeDeadlineSeconds: 3600`) and carries
the label `lookout.nerds.casa/node-shell`. On a node whose kubelet does not
answer, an amber sentence says the pod starts only once it is back. The sheet shows that Pod as it is
sent. The namespace (`default`) and the image (`busybox:stable`) can be
changed there and are remembered per cluster. This is full root on the
machine: every process and every file of the node, those of the other pods
included. Where the node has a shell of its own, `chroot /host` gives it;
Talos has none, so there the shell is the busybox of the pod's image, with
the node's files under `/host` (the sheet keeps this, and what becomes of
the pod, under a folded Details row). The namespace has to admit
privileged pods: Talos enforces the `baseline` Pod Security Standard
everywhere but `kube-system`.

The pod is checked with a server-side dry run, so a refusal by RBAC, Pod
Security or admission shows in the API server's words and the button stays
disabled; then comes the screen lock, the pod is created, and the sheet waits
for it to run, a minute and a half at most and through a network that drops,
telling why when it does not (the node cannot pull the image, say). It then
offers to delete the pod, or to wait for the same one again; another image or
namespace makes a new one. Cancel during the wait ends it and offers the same. The shell then opens in it like in any
container, as a terminal or line by line. A node shell pod that already runs
on the node is used again instead of creating another. Leaving the shell (its
Back, or in two panes a row, a tab, Settings or another cluster) asks
what becomes of the pod: Delete goes through the confirmation of any removal
(the request, a dry run, the screen lock), Keep leaves it running. A pod that
was kept is listed under Safety on the cluster's page, with Delete, until it
is gone. Lookout deletes a pod only after reading it and finding the label,
and deletes that very pod (a UID precondition); a read-only cluster refuses
the pod and its deletion. Pods created by older builds carry
`lookout.casa.nerds/node-shell` instead: they are listed, used again and
deleted the same way, one list per label, as a label selector cannot ask for
either of two keys.

The screen lock or a fingerprint unlocks one container's shell at a time,
until 10 min pass without a key or output, the app lock engages, or the app
spends more than 10 min in the background. Output stays on the screen and in
memory only, and nothing of a session or of a call to a Talos machine is
stored on the device. A
cluster can be set read-only: the data layer then refuses every write,
every shell and every port-forward before anything is sent, and the buttons are dimmed with the
reason.

A pod, a Service or a workload page forwards a port, from Forward port in
its bar (a button on a Service's page, in the menu elsewhere), as
`kubectl port-forward` does: a port of the device, on `127.0.0.1`
only, leads to a port of a pod through the API server's portforward
subresource. A pod offers the TCP ports its containers declare and any other
port typed in; a Service offers its ports, each led to its target port in
the first ready pod behind it (a Service that selects no pods, an
ExternalName among them, or declares no TCP port keeps the action dimmed and
says why); a workload offers the ports of its first
ready pod, else of the first that runs, as `kubectl` does. The sheet says when
the pod is not ready. The local port is the pod's own number when it is free and above
1023, else one the system picks. A port that looks like a web page (its
name, its `appProtocol`, a usual number) is marked `http` or `https`, which
the sheet lets you change; such a forward opens in a Custom Tab of the
browser, at `http://127.0.0.1:<port>`.

A forward through a Service or on a Deployment, a StatefulSet, a DaemonSet
or a ReplicaSet follows it: when its pod is gone, as after a rollout, the
connection goes to the pod that is ready there now, with nothing to do and
nothing lost of what the browser sent. For a workload, that is a pod it owns:
the labels of another can match its selector. The members of a StatefulSet are
not one another (a replica may refuse writes), nor are the pods of a DaemonSet:
the forward waits for the pod of the same name, or of the same node. A pod that
runs for a minute without being ready is taken when no other is. With no such pod, or for a
forward to a pod by its name once that pod is gone, the list, the notification
and the row on Now say that it leads nowhere. The first one looks for a ready
pod every 30 s and says so no more once one is there, or once a connection opens.

A forward passes the same gate as a shell: a read-only cluster refuses it,
and the screen lock is asked each time one starts. It then stays open when
you leave Lookout, held by a foreground service, until you stop it: the app
lock and the time away do not end it. Each forward has an ongoing
notification for as long as it runs (the local address, the pod or Service
and its port, the namespace and the cluster; with the app lock on, the
address and the cluster alone): a tap opens the list in the
app, Open in browser (a web page only) opens it, Copy URL (Copy address
when it is no web page) puts `http://127.0.0.1:<port>` (or
`127.0.0.1:<port>`) on the clipboard, and Stop ends that forward. Android
asks for the right to show notifications the first time; refused, the
forward still runs and shows in the list. The list of the forwards that
run, of every cluster, is one sheet, Port forwards: it opens when a forward
starts, from that notification, and from a row on Now that says how many
forwards run and where they listen, shown only while one runs. It gives each forward's address with a copy button,
the connections open and served, why the last one failed (nothing listens
on the port, the right to `pods/portforward` is missing) until the pod answers another, Open in browser
and Stop. Stopping closes the listener and every connection. Setting the
cluster read-only or removing its kubeconfig stops its forwards at once;
the service ends with the last one. Nothing of what passes through a
forward is kept. While a forward runs, any app on the device can connect to
its port.

The actions of a page sit in one bar at its bottom, above the navigation bar,
on every page that has some (objects, Argo CD apps, an alert, machines, etcd,
a cluster's settings): reads first, then changes, removals apart at the end,
and a menu for those that do not fit. The rule, and what stays out of the
bar, is in [`ui.md`](../ui.md).

Each fact has one place: Now's tiles give one number each and open the screen
that owns the detail; the cluster's page, Machines and
Search link to those screens by name without repeating their numbers. The
table of which surface owns what is in [`ui.md`](../ui.md), "One place per fact".
