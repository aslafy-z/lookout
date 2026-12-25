package casa.nerds.lookout.kube

import androidx.annotation.StringRes
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.io.IOException
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * Restarts the [picked] ones of [workloads], offered on the page of [name] for what [of] says of them.
 * Each is sent what `kubectl rollout restart` sends, one after the other, once each was checked.
 */
data class SeveralRestart(
  override val namespace: String,
  override val name: String,
  val workloads: List<WorkloadRef>,
  val picked: List<WorkloadRef> = workloads,
  val at: Instant = Instant.EPOCH,
  val of: Of = Of.READERS,
) : ModuleWrite {
  /** What the workloads are to the object whose page offers to restart them. */
  enum class Of(@StringRes val label: Int, @StringRes val title: Int, @StringRes val effect: Int) {
    /** Their containers read it, a ConfigMap or a Secret, as they started and before its last change. */
    READERS(R.string.write_readers, R.string.write_readers_title, R.string.write_readers_effect),

    /** It is their namespace. */
    NAMESPACE(R.string.write_restarts, R.string.write_restarts_title, R.string.write_restarts_effect),
  }

  override val module: IntegrationKind?
    get() = null

  override val label
    get() = of.label

  override val title
    get() = of.title

  override val effect
    get() = of.effect

  override val movesPods
    get() = true

  override val seldom
    get() = of == Of.NAMESPACE

  override val parts: List<WritePart>
    get() =
      listOfNotNull(
        WritePart.Options(listOf(WritePart.Option(R.string.write_restarts_all, picked.size == workloads.size, copy(picked = if (picked.size == workloads.size) emptyList() else workloads)))).takeIf { workloads.size > SOME },
        WritePart.Several(txt(R.string.write_restarts_which), workloads.map { w -> WritePart.Choice(shown(w), w in picked, copy(picked = if (w in picked) picked - w else workloads.filter { it in picked || it == w })) }),
      )

  /** The name of [workload], with its kind when another one has the same. */
  private fun shown(workload: WorkloadRef): String = if (workloads.count { it.name == workload.name } > 1) "${workload.kind}/${workload.name}" else workload.name

  override val asks: Txt?
    get() = if (picked.isEmpty()) txt(R.string.write_restarts_none) else null

  override fun askedAt(now: Instant): SeveralRestart = copy(at = now.truncatedTo(ChronoUnit.SECONDS))

  override suspend fun send(api: WriteApi): Sent {
    val reach = picked.map { it to TemplateReach.of(api.get(path(it))) }
    // A paused Deployment takes the change and replaces no pod until it is resumed.
    reach.firstOrNull { (_, r) -> r == TemplateReach.ONCE_RESUMED }?.let { (w, _) -> throw TxtException(txt(R.string.write_restarts_paused, shown(w))) }
    val body = """{"spec":{"template":{"metadata":{"annotations":{"kubectl.kubernetes.io/restartedAt":"$at"}}}}}"""
    val sent = mutableListOf<Sent>()
    for (w in picked) {
      try {
        sent += api.patch(path(w), body)
      } catch (e: IOException) {
        // While it is only checked none was restarted: the API server names the one it refuses.
        if (sent.isEmpty() || api.checking) throw e
        val done = picked.take(sent.size)
        throw PartlyDoneException(txt(R.string.write_restarts_partly, shown(w), e.message.orEmpty(), done.joinToString(transform = ::shown)), e, copy(workloads = workloads - done, picked = picked - done))
      }
    }
    val otherwise = reach.mapNotNull { (w, r) -> said(r)?.let { raw("${shown(w)}: ") + txt(it) } }
    return sent.last().copy(ahead = sent.dropLast(1), caution = if (otherwise.isEmpty()) null else otherwise.joined("\n"))
  }

  /** How a restart goes otherwise than pod after pod. */
  private fun said(reach: TemplateReach): Int? =
    when (reach) {
      TemplateReach.ALL_AT_ONCE -> R.string.write_restart_recreate_effect
      TemplateReach.FROM_PARTITION -> R.string.write_restart_partition_effect
      TemplateReach.ONCE_DELETED -> R.string.write_restart_on_delete_effect
      TemplateReach.ROLLOUT, TemplateReach.ONCE_RESUMED -> null
    }

  private fun path(workload: WorkloadRef): String = ResourceTypes.forKind(workload.kind)!!.path(workload.namespace, workload.name)

  companion object {
    /** From more than these on, one tap picks them all, or none. */
    private const val SOME = 3

    /**
     * Offered on the page of the [namespace] that holds [held], none picked: its workloads by [KubeWrites.RESTARTABLE].
     * Null when it has none, and while one of these kinds is among the [unread]: a list with some left out would not say so.
     */
    fun of(namespace: String, held: List<IndexedObject>, unread: List<String>): SeveralRestart? =
      held
        .filter { it.namespace == namespace && it.group == null && it.kind in KubeWrites.RESTARTABLE }
        .takeIf { it.isNotEmpty() && unread.none(KubeWrites.RESTARTABLE::contains) }
        ?.map { WorkloadRef(it.kind, namespace, it.name) }
        ?.sortedWith(compareBy({ it.name }, { it.kind }))
        ?.let { SeveralRestart("", namespace, it, picked = emptyList(), of = Of.NAMESPACE) }

    /** Offered on the page of the object [name] whose readers are [list]; null when none that can be restarted holds what it was before. */
    fun of(namespace: String, name: String, list: EntryList): SeveralRestart? =
      list.entries
        .filter { it.look }
        .mapNotNull { e -> e.target?.takeIf { it.kind in KubeWrites.RESTARTABLE && it.namespace != null }?.let { WorkloadRef(it.kind, it.namespace.orEmpty(), it.name) } }
        .takeIf { it.isNotEmpty() }
        ?.let { SeveralRestart(namespace, name, it) }
  }
}
