package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.few
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Who a binding names: a ServiceAccount of [namespace], or a User or a Group, which have none. */
data class Holder(val kind: String, val namespace: String?, val name: String)

/** One binding: it gives [role], a [roleKind], to [subjects] in [namespace], or in every one when null. */
data class Binding(val name: String, val namespace: String?, val roleKind: String, val role: String, val subjects: List<Holder>)

/** Who the bindings of a cluster give a role to, and which roles they give an account. */
object Bindings {
  const val GROUP = "rbac.authorization.k8s.io"

  /** The kinds a binding gives. */
  val ROLES = setOf("Role", "ClusterRole")

  private const val PATH = "/apis/$GROUP/v1"

  /** Every ServiceAccount is in this group, and in the one of its namespace, named after it. */
  private const val ACCOUNTS = "system:serviceaccounts"

  /** The most roles the page of an account reads for what they allow: a request each. */
  private const val ROLES_READ = 10

  /** The most namespaces a row names. */
  private const val NAMED = 3

  /** The [bindings] read; [failure] is why some of them were not. */
  data class Read(val bindings: List<Binding>, val failure: Throwable? = null)

  /** The bindings of [namespace] alone, which are all a Role of it can have. */
  suspend fun ofNamespace(client: KubeClient, namespace: String): Read = read { roleBindings(client, namespace) }

  /** Every binding of the cluster. Credentials that may not list those of every namespace get those of [namespace]. */
  suspend fun everywhere(client: KubeClient, namespace: String? = null): Read = coroutineScope {
    val cluster = async { read { client.raw(KubeClient.collection(PATH, "clusterrolebindings", null)).list("items").mapNotNull(::binding) } }
    val all = read { roleBindings(client, null) }
    val spaced = if (all.failure != null && namespace != null) all.copy(bindings = ofNamespace(client, namespace).bindings) else all
    Read(cluster.await().bindings + spaced.bindings, cluster.await().failure ?: spaced.failure)
  }

  private suspend fun roleBindings(client: KubeClient, namespace: String?): List<Binding> = client.raw(KubeClient.collection(PATH, "rolebindings", namespace)).list("items").mapNotNull(::binding)

  private suspend fun read(list: suspend () -> List<Binding>): Read =
    try {
      Read(list())
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Read(emptyList(), e)
    }

  /** [obj], a RoleBinding or a ClusterRoleBinding; null when it names no role. */
  fun binding(obj: JsonElement): Binding? {
    val role = obj.text("roleRef", "name") ?: return null
    return Binding(
      obj.text("metadata", "name").orEmpty(),
      obj.text("metadata", "namespace"),
      obj.text("roleRef", "kind").orEmpty(),
      role,
      obj.list("subjects").map { s -> Holder(s.text("kind").orEmpty(), s.text("namespace")?.ifEmpty { null }, s.text("name").orEmpty()) },
    )
  }

  /**
   * Who has [role], a [kind] (of [namespace] for a Role), one row each with where they have it:
   * those of every namespace first. The row of a ServiceAccount opens its page, that of a user or
   * a group, which have none, the binding.
   */
  fun holders(kind: String, namespace: String?, role: String, bindings: List<Binding>): List<Entry> =
    bindings
      .filter { it.roleKind == kind && it.role == role && (kind != "Role" || it.namespace == namespace) }
      .flatMap { b -> b.subjects.map { it to b } }
      .groupBy({ it.first }, { it.second })
      .toList()
      .sortedWith(compareBy({ (_, by) -> by.none { it.namespace == null } }, { (who, _) -> who.name }))
      .map { (who, by) ->
        val target = if (who.kind == "ServiceAccount") Ref("ServiceAccount", who.namespace, who.name) else by.first().ref
        Entry(who.name, listOfNotNull(raw(who.kind), who.namespace?.let(::raw), place(by).takeIf { kind != "Role" }).joined(" · "), target = target)
      }

  /**
   * The roles the ServiceAccount [name] of [namespace] has, one row each with where: its own
   * first, then those every account, or every account of its namespace, is given. What anyone
   * signed in may do is left out.
   */
  fun given(namespace: String, name: String, bindings: List<Binding>): List<Entry> {
    fun has(who: Holder) = (who.kind == "ServiceAccount" && who.name == name && who.namespace == namespace) || (who.kind == "User" && who.name == "system:serviceaccount:$namespace:$name")
    val groups = listOf(ACCOUNTS to txt(R.string.binding_as_account), "$ACCOUNTS:$namespace" to txt(R.string.binding_as_account_of, namespace))
    return roles(bindings.filter { b -> b.subjects.any(::has) }, null) + groups.flatMap { (group, why) -> roles(bindings.filter { b -> b.subjects.any { it.kind == "Group" && it.name == group } }, why) }
  }

  private fun roles(bindings: List<Binding>, why: Txt?): List<Entry> =
    bindings
      // Roles of the same name in two namespaces are two roles.
      .groupBy { Triple(it.roleKind, it.role, it.namespace.takeIf { _ -> it.roleKind == "Role" }) }
      .toList()
      .sortedWith(compareBy({ (_, by) -> by.none { it.namespace == null } }, { (role, _) -> role.second }))
      .map { (role, by) -> Entry(role.second, listOfNotNull(raw(role.first), place(by), why).joined(" · "), target = Ref(role.first, role.third, role.second, GROUP)) }

  /** The [roles] of an account as they were read, null for one the cluster does not have; [unread] are the others. */
  class Allowed(val roles: Map<Ref, JsonObject?> = emptyMap(), val unread: List<Ref> = emptyList()) {
    /** Whether the cluster does not have the role [ref] names, though a binding gives it. */
    fun lacks(ref: Ref?): Boolean = ref != null && ref in roles.keys && roles[ref] == null
  }

  /** The roles that [bindings] give the ServiceAccount [name] of [namespace], [ROLES_READ] of them at most. */
  suspend fun allowed(client: KubeClient, namespace: String, name: String, bindings: List<Binding>): Allowed = coroutineScope {
    val roles = given(namespace, name, bindings).mapNotNull { it.target }.distinct()
    val read = roles.take(ROLES_READ).map { ref -> async { ref to role(client, ref) } }.awaitAll()
    Allowed(read.mapNotNull { (ref, role) -> role?.let { ref to it.obj } }.toMap(), read.filter { it.second == null }.map { it.first } + roles.drop(ROLES_READ))
  }

  private class Role(val obj: JsonObject?)

  /** The role [ref] names, without an object when it is not there; null when it could not be read. */
  private suspend fun role(client: KubeClient, ref: Ref): Role? =
    try {
      Role(client.raw(KubeClient.collection(PATH, if (ref.namespace == null) "clusterroles" else "roles", ref.namespace) + "/" + ref.name))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if ((e as? KubeApiException)?.code == 404) Role(null) else null
    }

  /** What the roles of an account let it do, those that hold a `*` first; each rule names its role where several were read. Null when it has none. */
  private fun rules(allowed: Allowed): EntryList? {
    val read = allowed.roles.mapNotNull { (ref, role) -> role?.let { ref.name to it } }
    val entries =
      read
        .flatMap { (name, role) -> role.list("rules").map { it to name } }
        .groupBy({ it.first }, { it.second })
        .toList()
        .sortedByDescending { (rule, _) -> ClusterPages.wide(rule) }
        .map { (rule, roles) -> ClusterPages.rule(rule).let { if (read.size > 1) it.copy(detail = listOfNotNull(it.detail, raw(roles.distinct().joinToString())).joined(" · ")) else it } }
    val unread = allowed.unread.map { it.name }.takeIf { it.isNotEmpty() }?.let { listOf(few(it, NAMED)) }.orEmpty()
    return EntryList("rules", txt(R.string.list_rules), entries, unread = unread).takeIf { entries.isNotEmpty() || unread.isNotEmpty() }
  }

  /** Where [bindings] of one role give it. */
  private fun place(bindings: List<Binding>): Txt {
    if (bindings.any { it.namespace == null }) return txt(R.string.binding_everywhere)
    return txt(R.string.binding_in, few(bindings.mapNotNull { it.namespace }.distinct().sorted(), NAMED))
  }

  private val Binding.ref: Ref
    get() = Ref(if (namespace == null) "ClusterRoleBinding" else "RoleBinding", namespace, name, GROUP)

  /**
   * The page of the ServiceAccount [obj]: its roles and what they allow, the [pods] of its namespace that run as it
   * (null when they were not read), the secrets it pulls images with, and whether its pods get a
   * token. [unread] is why some bindings are missing.
   */
  fun account(obj: JsonObject, read: Read, pods: List<KubePod>?, unread: Txt? = null, allowed: Allowed = Allowed()): KindPage {
    val namespace = obj.text("metadata", "namespace").orEmpty()
    val name = obj.text("metadata", "name").orEmpty()
    val running = pods?.filter { (it.spec.serviceAccountName ?: TemplateRefs.DEFAULT_ACCOUNT) == name }?.sortedBy { it.metadata.name }?.map(::podEntry)
    return KindPage(
      rows = listOfNotNull(row(R.string.label_token_mounted, txt(R.string.word_no)).takeIf { obj.text("automountServiceAccountToken") == "false" }, unread?.let(::missing)),
      listTitle = txt(R.string.list_roles),
      entries = given(namespace, name, read.bindings).map { role -> if (allowed.lacks(role.target)) role.copy(detail = joined(" · ", txt(R.string.role_gone), role.detail), ok = false) else role },
      links = obj.list("imagePullSecrets").mapNotNull { it.text("name") }.map { txt(R.string.link_secret) to Ref("Secret", namespace, it) },
      lists = listOfNotNull(rules(allowed), running?.let { EntryList("pods", txt(R.string.list_run_as_it), it, txt(R.string.account_no_pod)) }),
      empty = txt(R.string.account_no_role).takeIf { unread == null },
    )
  }

  /** [page], the rules of the role [name], a [kind] (of [namespace] for a Role), with who has it. [unread] is why some bindings are missing. */
  fun held(page: KindPage, kind: String, namespace: String?, name: String, read: Read, unread: Txt? = null): KindPage {
    val holders = holders(kind, namespace, name, read.bindings)
    val list = EntryList("holders", txt(R.string.list_given_to), holders, txt(R.string.binding_nobody)).takeIf { unread == null || holders.isNotEmpty() }
    return page.copy(rows = page.rows + listOfNotNull(unread?.let(::missing)), lists = page.lists + listOfNotNull(list))
  }

  private fun missing(why: Txt) = row(R.string.label_bindings, txt(R.string.bindings_unread, why))
}
