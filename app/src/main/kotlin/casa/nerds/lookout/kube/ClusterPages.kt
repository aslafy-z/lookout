package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The pages of the kinds that set what a cluster allows: its quotas and limit ranges, its storage classes, its roles and their bindings. */
object ClusterPages {
  private const val STORAGE = "storage.k8s.io"
  private const val RBAC = "rbac.authorization.k8s.io"

  /** The page of [obj], of [kind] in [group]; null for a kind that has none here. */
  fun of(group: String, kind: String, obj: JsonObject): KindPage? =
    when (group to kind) {
      Dra.GROUP to Dra.CLAIM -> DraPages.claim(obj)
      Dra.GROUP to Dra.SLICE -> DraPages.slice(obj)
      "" to "ResourceQuota" -> quota(obj)
      "" to "LimitRange" -> KindPage(rows = Namespaces.limits(obj))
      "" to "PersistentVolume" -> PersistentVolumes.page(obj)
      STORAGE to "StorageClass" -> storageClass(obj)
      STORAGE to VolumeAttachments.KIND -> VolumeAttachments.page(obj)
      "networking.k8s.io" to "IngressClass" -> ingressClass(obj)
      "scheduling.k8s.io" to "PriorityClass" -> priorityClass(obj)
      RBAC to "ClusterRole", RBAC to "Role" -> role(obj)
      RBAC to "ClusterRoleBinding", RBAC to "RoleBinding" -> binding(obj)
      VolumeSnapshots.GROUP to "VolumeSnapshot" -> VolumeSnapshots.snapshot(obj)
      VolumeSnapshots.GROUP to "VolumeSnapshotContent" -> VolumeSnapshots.content(obj)
      SigningRequests.GROUP to "CertificateSigningRequest" -> SigningRequests.page(obj)
      Deletes.CRD_GROUP to "CustomResourceDefinition" -> definition(obj)
      else -> null
    }

  /**
   * The kind a CustomResourceDefinition defines, by the names people type for it. The API server
   * keeps an object in the version it was last written in: a definition that drops one of those
   * versions is refused, which stops the upgrade of an operator.
   */
  private fun definition(obj: JsonObject): KindPage {
    val names = obj.at("spec", "names")
    val stored = obj.list("spec", "versions").firstOrNull { it.text("storage") == "true" }?.text("name")
    val before = obj.list("status", "storedVersions").mapNotNull { it.text() } - listOfNotNull(stored).toSet()
    val kept = before.map { Entry(it, txt(R.string.definition_kept_before)) } + listOfNotNull(stored?.let { Entry(it, txt(R.string.definition_kept_now)) })
    return KindPage(
      rows =
        listOfNotNull(
          names.text("kind")?.let { row(R.string.label_defines, it) },
          names.list("shortNames").mapNotNull { it.text() }.takeIf { it.isNotEmpty() }?.let { row(R.string.label_short_names, it.joinToString()) },
          row(R.string.label_scope, txt(if (obj.text("spec", "scope") == "Cluster") R.string.definition_cluster_wide else R.string.definition_in_namespaces)),
        ),
      lists = if (before.isEmpty()) emptyList() else listOf(EntryList("kept", txt(R.string.list_stored_versions), kept)),
    )
  }

  /** What a ResourceQuota counts, when its scopes leave pods out. What is used of its caps is read by [Namespaces.quotas], as on the page of its namespace. */
  private fun quota(obj: JsonObject): KindPage {
    val named = obj.list("spec", "scopes").mapNotNull { it.text() }
    val selected =
      obj.list("spec", "scopeSelector", "matchExpressions").map { e ->
        listOfNotNull(e.text("scopeName"), e.text("operator").takeIf { it != "Exists" }, e.list("values").mapNotNull { it.text() }.joinToString().ifEmpty { null }).joinToString(" ")
      }
    return KindPage(rows = listOfNotNull((named + selected).takeIf { it.isNotEmpty() }?.let { row(R.string.label_applies_to, it.joinToString(" · ")) }))
  }

  /** Whether the claims that name no class get the StorageClass [obj]. */
  fun isDefaultClass(obj: JsonObject): Boolean = DEFAULT_CLASS.any { obj.at("metadata", "annotations").text(it) == "true" }

  /** The same of a [storageClass] read with the claims. */
  fun isDefault(storageClass: StorageClass): Boolean = DEFAULT_CLASS.any { storageClass.metadata.annotations[it] == "true" }

  /** What becomes of the volumes of a StorageClass; a field it leaves out reads as the API server takes it. */
  private fun storageClass(obj: JsonObject): KindPage {
    return KindPage(
      rows =
        listOfNotNull(
          obj.text("provisioner")?.let { row(R.string.label_provisioner, it) },
          row(R.string.label_reclaim_policy, reclaim(obj.text("reclaimPolicy") ?: "Delete")),
          row(R.string.label_volume_binding, binding(obj.text("volumeBindingMode") ?: "Immediate")),
          row(R.string.label_volumes_grow, yesNo(obj.text("allowVolumeExpansion") == "true")),
          row(R.string.label_default_class, yesNo(isDefaultClass(obj))),
        )
    )
  }

  private fun reclaim(policy: String): Txt =
    when (policy) {
      "Delete" -> txt(R.string.class_reclaim_delete)
      "Retain" -> txt(R.string.class_reclaim_retain)
      else -> raw(policy)
    }

  private fun binding(mode: String): Txt =
    when (mode) {
      "Immediate" -> txt(R.string.class_binding_now)
      Attention.WAIT_FOR_CONSUMER -> txt(R.string.class_binding_waits)
      else -> raw(mode)
    }

  /** Which controller serves the Ingresses of an IngressClass, and whether it takes those that name no class. */
  private fun ingressClass(obj: JsonObject): KindPage {
    val parameters = listOfNotNull(obj.text("spec", "parameters", "kind"), obj.text("spec", "parameters", "name"))
    return KindPage(
      rows =
        listOfNotNull(
          obj.text("spec", "controller")?.let { row(R.string.label_controller, it) },
          parameters.takeIf { it.isNotEmpty() }?.let { row(R.string.label_parameters, it.joinToString(" ")) },
          row(R.string.label_default_class, yesNo(obj.at("metadata", "annotations").text(DEFAULT_INGRESS_CLASS) == "true")),
        )
    )
  }

  /** What the number of a PriorityClass does for its pods; a field it leaves out reads as the API server takes it. */
  private fun priorityClass(obj: JsonObject): KindPage =
    KindPage(
      rows =
        listOfNotNull(
          obj.text("value")?.let { row(R.string.label_priority, it) },
          row(R.string.label_evicts, yesNo(obj.text("preemptionPolicy") != "Never")),
          row(R.string.label_default_class, yesNo(obj.text("globalDefault") == "true")),
          obj.text("description")?.ifEmpty { null }?.let { row(R.string.label_description, it) },
        )
    )

  private fun yesNo(value: Boolean): Txt = txt(if (value) R.string.word_yes else R.string.word_no)

  /**
   * The rules of a role, one row each, those that hold a `*` first: a long list is cut after a few.
   * One made of other roles says which labels they carry; an empty selector takes every ClusterRole.
   */
  private fun role(obj: JsonObject): KindPage {
    val madeOf = obj.list("aggregationRule", "clusterRoleSelectors").map { s -> LabelSelectors.text(s)?.let(::raw) ?: txt(R.string.role_any_label) }
    return KindPage(
      rows = listOfNotNull(madeOf.takeIf { it.isNotEmpty() }?.let { row(R.string.label_aggregates, it.joined(" · ")) }),
      listTitle = txt(R.string.list_rules),
      entries = obj.list("rules").sortedByDescending(::wide).map(::rule),
      empty = txt(R.string.role_no_rule),
    )
  }

  /** Whether [rule] gives every verb, or holds for every resource or path. */
  private fun wide(rule: JsonElement): Boolean = listOf("verbs", "resources", "nonResourceURLs").any { field -> rule.list(field).any { it.text() == "*" } }

  /** What a rule is about, resources or paths of the API server, and what it lets do with them. The core group alone goes without saying. */
  private fun rule(rule: JsonElement): Entry {
    fun all(field: String) = rule.list(field).mapNotNull { it.text() }
    val verbs = all("verbs")
    val groups = all("apiGroups").map { if (it.isEmpty()) txt(R.string.managed_kind_core) else raw(it) }
    val names = all("resourceNames")
    return Entry(
      (all("resources") + all("nonResourceURLs")).joinToString(),
      if ("*" in verbs) txt(R.string.role_every_verb) else raw(verbs.joinToString()),
      facts =
        listOfNotNull(
          groups.takeIf { all("apiGroups").any(String::isNotEmpty) }?.let { row(R.string.label_api_groups, it.joined(", ")) },
          names.takeIf { it.isNotEmpty() }?.let { row(R.string.label_only_named, it.joinToString()) },
        ),
    )
  }

  /** The role a binding gives, on its chip, and who it gives it to. */
  private fun binding(obj: JsonObject): KindPage {
    val kind = obj.text("roleRef", "kind")
    val name = obj.text("roleRef", "name")
    val role = if (kind == null || name == null) null else raw(kind.lowercase()) to Ref(kind, obj.text("metadata", "namespace").takeIf { kind == "Role" }, name, RBAC)
    return KindPage(
      listTitle = txt(R.string.list_given_to),
      entries =
        obj.list("subjects").map { s ->
          val who = s.text("name").orEmpty()
          val ns = s.text("namespace")
          Entry(who, raw(listOfNotNull(s.text("kind"), ns).joinToString(" · ")), target = Ref("ServiceAccount", ns, who).takeIf { s.text("kind") == "ServiceAccount" && ns != null })
        },
      links = listOfNotNull(role),
      empty = txt(R.string.binding_nobody),
    )
  }

  /** The annotation that makes an IngressClass the one of the Ingresses that name none. */
  private const val DEFAULT_INGRESS_CLASS = "ingressclass.kubernetes.io/is-default-class"

  /** The annotations that make a StorageClass the one of the claims that name none. */
  private val DEFAULT_CLASS = listOf("storageclass.kubernetes.io/is-default-class", "storageclass.beta.kubernetes.io/is-default-class")
}
