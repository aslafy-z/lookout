package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** Which apps belong to a project: those naming it, in its own namespace or one of [sourceNamespaces] (patterns). */
data class ArgoProjectScope(val name: String, val namespace: String, val sourceNamespaces: List<String>)

/** What the page of an AppProject draws below its rows: its roles, and the apps in it when the Argo CD integration is on. */
data class ArgoProjectView(val roles: List<Entry>, val scope: ArgoProjectScope?)

/** The orphan ignore list of an app's project, and whether the project was [read]: when not, the list is empty. */
data class ArgoOrphanIgnores(val entries: List<OrphanIgnore>, val read: Boolean)

/** The project an app names, as its page shows it: where it is, and whether its sync windows keep the app from syncing now. */
data class ArgoAppProject(val name: String, val namespace: String, val block: SyncBlock?)

/**
 * One entry of a project's `spec.orphanedResources.ignore`: objects Argo CD does not count as
 * orphans. As Argo CD matches it: [kind] empty or a glob, [group] a glob (empty is the core
 * group), [name] empty or a glob.
 */
data class OrphanIgnore(val group: String, val kind: String, val name: String) {
  fun matches(group: String, kind: String, name: String): Boolean =
    (this.kind.isEmpty() || globMatches(this.kind, kind)) && globMatches(this.group, group) && (this.name.isEmpty() || globMatches(this.name, name))
}

/**
 * The page of an Argo CD AppProject, at a version [KnownVersions] lists for it. Every field is
 * read where it is and left out when it is not, so a field Argo CD adds changes nothing; an
 * AppProject of another version gets no designed page.
 */
object ArgoProjects {
  const val GROUP = KnownVersions.ARGO
  const val KIND = "AppProject"

  /** Whether [obj] is at a version this page knows; one without `apiVersion` was read at such a version. */
  fun knows(obj: JsonObject): Boolean {
    val apiVersion = obj.text("apiVersion") ?: return true
    return apiVersion.substringBefore('/') == GROUP && KnownVersions.pick(GROUP, KIND, listOf(apiVersion.substringAfter('/'))) != null
  }

  /** The path of the AppProjects named [name] in every namespace, at [version]. */
  fun namedPath(version: String, name: String): String = "/apis/$GROUP/$version/appprojects?fieldSelector=" + java.net.URLEncoder.encode("metadata.name=$name", "UTF-8")

  /** The path of the AppProject [name] of [namespace], at [version]. */
  fun path(version: String, namespace: String, name: String): String = "/apis/$GROUP/$version/namespaces/$namespace/appprojects/$name"

  /** The project [name] of an app in [appNamespace], from a list of AppProjects: the one beside the app first. */
  fun pick(list: JsonObject, name: String, appNamespace: String): JsonObject? {
    val named = (list["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.filter { it.at("metadata", "name")?.text() == name }
    return named.firstOrNull { it.at("metadata", "namespace")?.text() == appNamespace } ?: named.firstOrNull()
  }

  /** The project of [app] as its page links it: [project] when it was read, else by name beside the app. */
  fun forApp(app: ArgoApp, project: JsonObject?, now: Instant): ArgoAppProject? {
    val name = app.spec.project.ifEmpty { return null }
    val known = project?.takeIf { knows(it) }
    val namespace = known?.at("metadata", "namespace")?.text() ?: app.metadata.namespace
    return ArgoAppProject(name, namespace, known?.let { SyncWindows.block(SyncWindow.of(it), app, now) })
  }

  /**
   * The orphan ignore list of project [name] for an app in [appNamespace], from the read of
   * [namedPath]: null until the read answers; empty and not [ArgoOrphanIgnores.read] when it failed
   * or found no such project.
   */
  fun orphanIgnores(read: Loaded<JsonObject?>, name: String, appNamespace: String): ArgoOrphanIgnores? {
    val project = read.value?.let { pick(it, name, appNamespace) }
    return when {
      project != null -> ArgoOrphanIgnores(orphanIgnores(project), read = true)
      read.value != null || read.fetchedAt > 0 || read.error != null -> ArgoOrphanIgnores(emptyList(), read = false)
      else -> null
    }
  }

  /** What [project] tells Argo CD not to count as an orphan; none when it was not read. */
  fun orphanIgnores(project: JsonObject?): List<OrphanIgnore> =
    (project?.takeIf { knows(it) }?.at("spec", "orphanedResources", "ignore") as? JsonArray).orEmpty().mapNotNull { e ->
      (e as? JsonObject)?.let { OrphanIgnore(it.at("group")?.text().orEmpty(), it.at("kind")?.text().orEmpty(), it.at("name")?.text().orEmpty()) }
    }

  /** The apps of [all] that are in the project of [scope], the ones that need a look first. */
  fun apps(all: List<ArgoApp>, scope: ArgoProjectScope): List<ArgoApp> =
    all
      .filter { a -> a.spec.project == scope.name && (a.metadata.namespace == scope.namespace || scope.sourceNamespaces.any { globMatches(it, a.metadata.namespace) }) }
      .sortedWith(compareBy<ArgoApp> { Argo.rank(it) }.thenBy { it.metadata.name }.thenBy { it.metadata.namespace })

  /** The page of an AppProject; null at a version this page does not know. */
  fun page(obj: JsonObject, now: Instant = Instant.now()): KindPage? {
    if (!knows(obj)) return null
    val spec = obj.at("spec") as? JsonObject ?: JsonObject(emptyMap())
    val windows = SyncWindow.of(obj)
    val open = windows.filter { it.active(now) }
    val headline =
      when {
        windows.any { !it.readable } -> txt(R.string.argo_project_unreadable)
        open.any { it.deny } -> txt(R.string.argo_project_deny_open)
        windows.any { !it.deny } && open.none { !it.deny } -> txt(R.string.argo_project_outside_allow)
        else -> null
      }
    val repos = spec.texts("sourceRepos")
    val orphaned = spec["orphanedResources"] as? JsonObject
    val keys = (spec["signatureKeys"] as? JsonArray).orEmpty().size
    val rows =
      listOfNotNull(
        spec.text("description")?.takeIf { it.isNotBlank() }?.let { row(R.string.label_description, it) },
        row(R.string.argo_project_repos, if (repos == listOf("*")) txt(R.string.argo_project_any_repo) else if (repos.isEmpty()) txt(R.string.word_none) else raw(repos.joinToString("\n"))),
        spec.texts("sourceNamespaces").takeIf { it.isNotEmpty() }?.let { row(R.string.argo_project_source_namespaces, it.joinToString("\n")) },
        row(R.string.argo_project_destinations, destinations(spec).ifEmpty { null }?.let { raw(it.joinToString("\n")) } ?: txt(R.string.word_none)),
        row(R.string.argo_project_cluster_kinds, clusterKinds(spec)),
        row(R.string.argo_project_namespaced_kinds, namespacedKinds(spec)),
        orphaned?.let { row(R.string.argo_project_orphaned, orphanedWords(it)) },
        keys.takeIf { it > 0 }?.let { row(R.string.argo_project_signature_keys, plural(R.plurals.argo_project_keys, it, it)) },
      )
    return KindPage(
      rows = rows,
      listTitle = txt(R.string.argo_project_windows, windows.size).takeIf { windows.isNotEmpty() },
      entries = windows.map { window(it, now) },
      headline = headline,
    )
  }

  /** The roles of an AppProject and, with [withApps], what tells its apps; null at a version this page does not know. */
  fun view(obj: JsonObject, withApps: Boolean): ArgoProjectView? {
    if (!knows(obj)) return null
    val spec = obj.at("spec") as? JsonObject
    val roles =
      (spec?.get("roles") as? JsonArray).orEmpty().mapNotNull { r ->
        val role = r as? JsonObject ?: return@mapNotNull null
        val name = role.text("name") ?: return@mapNotNull null
        // A role's tokens are credentials: the page names none of them, nor how many there are.
        val policies = role.texts("policies").size
        Entry(
          name,
          detail = role.text("description")?.takeIf { it.isNotBlank() }?.let(::raw),
          facts =
            listOfNotNull(
              txt(R.string.argo_project_policies) to plural(R.plurals.argo_project_policy_count, policies, policies),
              role.texts("groups").takeIf { it.isNotEmpty() }?.let { txt(R.string.list_groups) to raw(it.joinToString(", ")) },
            ),
        )
      }
    val name = obj.at("metadata", "name")?.text()
    val namespace = obj.at("metadata", "namespace")?.text()
    val scope = if (withApps && name != null && namespace != null) ArgoProjectScope(name, namespace, spec?.texts("sourceNamespaces").orEmpty()) else null
    return ArgoProjectView(roles, scope)
  }

  /** One destination a line: its cluster (API server or Argo CD's name for it) and its namespace. */
  private fun destinations(spec: JsonObject): List<String> =
    (spec["destinations"] as? JsonArray).orEmpty().mapNotNull { d ->
      val o = d as? JsonObject ?: return@mapNotNull null
      listOfNotNull(o.text("server") ?: o.text("name"), o.text("namespace")).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { null }
    }

  /**
   * The cluster-scoped kinds the project's apps may create, as Argo CD decides it: only those of
   * the allow list (none when it is empty), less those of the deny list.
   */
  fun clusterKinds(spec: JsonObject): Txt {
    val allow = kinds(spec, "clusterResourceWhitelist")
    val deny = kinds(spec, "clusterResourceBlacklist")
    return when {
      allow.isEmpty() -> txt(R.string.argo_project_cluster_none)
      allow.any { it.everything } -> if (deny.isEmpty()) txt(R.string.argo_project_cluster_any) else txt(R.string.argo_project_cluster_any_except, words(deny))
      deny.isEmpty() -> txt(R.string.argo_project_only, words(allow))
      else -> txt(R.string.argo_project_only_except, words(allow), words(deny))
    }
  }

  /**
   * The namespaced kinds the project's apps may create, as Argo CD decides it: any when there is
   * no allow list, none when it is there and empty, else only those it has; less those of the
   * deny list.
   */
  fun namespacedKinds(spec: JsonObject): Txt {
    val listed = spec["namespaceResourceWhitelist"] as? JsonArray
    val allow = kinds(spec, "namespaceResourceWhitelist")
    val deny = kinds(spec, "namespaceResourceBlacklist")
    return when {
      listed != null && allow.isEmpty() -> txt(R.string.argo_project_namespaced_none)
      listed == null || allow.any { it.everything } -> if (deny.isEmpty()) txt(R.string.argo_project_namespaced_any) else txt(R.string.argo_project_namespaced_any_except, words(deny))
      deny.isEmpty() -> txt(R.string.argo_project_only, words(allow))
      else -> txt(R.string.argo_project_only_except, words(allow), words(deny))
    }
  }

  /** A group and kind of an allow or deny list, `*` standing for any; [name] narrows it to objects of that name (Argo CD 3.1 and later). */
  private data class GroupKind(val group: String, val kind: String, val name: String?) {
    val everything: Boolean
      get() = group == "*" && kind == "*" && name.isNullOrEmpty()
  }

  private fun kinds(spec: JsonObject, key: String): List<GroupKind> =
    (spec[key] as? JsonArray).orEmpty().mapNotNull { e ->
      val o = e as? JsonObject ?: return@mapNotNull null
      GroupKind(o.text("group").orEmpty(), o.text("kind") ?: return@mapNotNull null, o.text("name")?.takeIf { it.isNotEmpty() && it != "*" })
    }

  /** Kinds by their name, which says enough in a list of what may be created: `NetworkPolicy`, `any kind of apps`. */
  private fun words(kinds: List<GroupKind>): Txt =
    kinds
      .map { k ->
        val kind =
          when {
            k.kind != "*" -> raw(k.kind)
            k.group == "*" -> txt(R.string.argo_project_any_kind)
            k.group.isEmpty() -> txt(R.string.argo_project_any_core_kind)
            else -> txt(R.string.argo_project_any_kind_of, k.group)
          }
        k.name?.let { txt(R.string.argo_project_kind_named, kind, it) } ?: kind
      }
      .distinct()
      .joined(", ")

  private fun orphanedWords(o: JsonObject): Txt {
    val warn = (o["warn"] as? JsonPrimitive)?.booleanOrNull ?: false
    val ignored = (o["ignore"] as? JsonArray).orEmpty().size
    return listOfNotNull(txt(if (warn) R.string.argo_project_orphaned_warn else R.string.argo_project_orphaned_on), ignored.takeIf { it > 0 }?.let { plural(R.plurals.argo_project_orphaned_ignored, it, it) }).joined(" · ")
  }

  /** A sync window as a row: kind and schedule, whether it is open and for how long, and what it applies to. */
  private fun window(w: SyncWindow, now: Instant): Entry {
    val state =
      when {
        !w.readable -> txt(R.string.argo_window_unreadable)
        w.active(now) -> w.endsAt(now)?.let { txt(R.string.argo_window_open_until, ObjectFacts.age(Duration.between(now, it))) } ?: txt(R.string.argo_window_open)
        else -> w.nextStart(now)?.let { txt(R.string.argo_window_opens_in, ObjectFacts.age(Duration.between(now, it))) } ?: txt(R.string.argo_window_closed)
      }
    val lists = listOf(w.applications, w.namespaces, w.clusters).count { it.isNotEmpty() }
    return Entry(
      "${w.kind} ${w.schedule}",
      detail = state,
      // Labels stay short: a row's labels have a narrow column of their own.
      facts =
        listOfNotNull(
          w.description?.let { txt(R.string.argo_window_note) to raw(it) },
          w.duration.takeIf { it.isNotEmpty() }?.let { txt(R.string.argo_window_lasts) to raw(it) },
          w.zone?.takeIf { it.isNotEmpty() }?.let { txt(R.string.label_zone) to raw(it) },
          w.applications.takeIf { it.isNotEmpty() }?.let { txt(R.string.argo_window_apps) to raw(it.joinToString(", ")) },
          w.namespaces.takeIf { it.isNotEmpty() }?.let { txt(R.string.argo_window_namespaces) to raw(it.joinToString(", ")) },
          w.clusters.takeIf { it.isNotEmpty() }?.let { txt(R.string.argo_window_clusters) to raw(it.joinToString(", ")) },
          if (lists == 0) txt(R.string.argo_window_applies) to txt(R.string.argo_window_no_app) else null,
          if (w.all && lists > 1) txt(R.string.argo_window_applies) to txt(R.string.argo_window_all_lists) else null,
          if (w.manualSync) txt(R.string.argo_window_manual) to txt(R.string.argo_window_manual_allowed) else null,
        ),
    )
  }

  private fun JsonElement.at(vararg keys: String): JsonElement? {
    var current: JsonElement = this
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return current
  }

  private fun JsonElement.text(): String? = (this as? JsonPrimitive)?.contentOrNull

  private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

  private fun JsonObject.texts(key: String): List<String> = (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
}
