package casa.nerds.lookout.kube

import casa.nerds.lookout.text.Txt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Who a binding names: a ServiceAccount of [namespace], or a User or a Group, which have none. */
data class Subject(val kind: String, val namespace: String?, val name: String)

/** One binding: it gives [role], a [roleKind], to [subjects] in [namespace], or in every one when null. */
data class Binding(val name: String, val namespace: String?, val roleKind: String, val role: String, val subjects: List<Subject>)

/** Who the bindings of a cluster give a role to, and which roles they give an account. */
@Suppress("UNUSED_PARAMETER", "RedundantSuspendModifier")
object Bindings {
  /** The [bindings] read; [failure] is why some of them were not. */
  data class Read(val bindings: List<Binding>, val failure: Throwable? = null)

  suspend fun ofNamespace(client: KubeClient, namespace: String): Read = Read(emptyList())

  suspend fun everywhere(client: KubeClient, namespace: String? = null): Read = Read(emptyList())

  fun binding(obj: JsonElement): Binding? = null

  fun holders(kind: String, namespace: String?, role: String, bindings: List<Binding>): List<Entry> = emptyList()

  fun given(namespace: String, name: String, bindings: List<Binding>): List<Entry> = emptyList()

  fun account(obj: JsonObject, read: Read, pods: List<KubePod>?, unread: Txt? = null): KindPage = KindPage()

  fun held(page: KindPage, kind: String, namespace: String?, name: String, read: Read, unread: Txt? = null): KindPage = page
}
