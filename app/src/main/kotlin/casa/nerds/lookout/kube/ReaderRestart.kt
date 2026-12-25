package casa.nerds.lookout.kube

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
 * Restarts the [picked] ones of the [readers] of the ConfigMap or the Secret [name]: workloads whose
 * containers read it as they started, before its last change. Each is sent what `kubectl rollout
 * restart` sends, one after the other, once each was checked.
 */
data class ReaderRestart(override val namespace: String, override val name: String, val readers: List<WorkloadRef>, val picked: List<WorkloadRef> = readers, val at: Instant = Instant.EPOCH) : ModuleWrite {
  override val module: IntegrationKind?
    get() = null

  override val label
    get() = R.string.write_readers

  override val title
    get() = R.string.write_readers_title

  override val effect
    get() = R.string.write_readers_effect

  override val movesPods
    get() = true

  override val parts: List<WritePart>
    get() = listOf(WritePart.Several(txt(R.string.write_readers_which), readers.map { r -> WritePart.Choice(shown(r), r in picked, copy(picked = if (r in picked) picked - r else readers.filter { it in picked || it == r })) }))

  /** The name of [reader], with its kind when another one has the same. */
  private fun shown(reader: WorkloadRef): String = if (readers.count { it.name == reader.name } > 1) "${reader.kind}/${reader.name}" else reader.name

  override val asks: Txt?
    get() = if (picked.isEmpty()) txt(R.string.write_readers_none) else null

  override fun askedAt(now: Instant): ReaderRestart = copy(at = now.truncatedTo(ChronoUnit.SECONDS))

  override suspend fun send(api: WriteApi): Sent {
    val reach = picked.map { it to TemplateReach.of(api.get(path(it))) }
    // A paused Deployment takes the change and replaces no pod until it is resumed.
    reach.firstOrNull { (_, r) -> r == TemplateReach.ONCE_RESUMED }?.let { (w, _) -> throw TxtException(txt(R.string.write_readers_paused, shown(w))) }
    val body = """{"spec":{"template":{"metadata":{"annotations":{"kubectl.kubernetes.io/restartedAt":"$at"}}}}}"""
    val sent = mutableListOf<Sent>()
    for (w in picked) {
      try {
        sent += api.patch(path(w), body)
      } catch (e: IOException) {
        // While it is only checked none was restarted: the API server names the one it refuses.
        if (sent.isEmpty() || api.checking) throw e
        val done = picked.take(sent.size)
        throw PartlyDoneException(txt(R.string.write_readers_partly, shown(w), e.message.orEmpty(), done.joinToString(transform = ::shown)), e, copy(readers = readers - done, picked = picked - done))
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
    /** Offered on the page of the object [name] whose readers are [list]; null when none that can be restarted holds what it was before. */
    fun of(namespace: String, name: String, list: EntryList): ReaderRestart? =
      list.entries
        .filter { it.look }
        .mapNotNull { e -> e.target?.takeIf { it.kind in KubeWrites.RESTARTABLE && it.namespace != null }?.let { WorkloadRef(it.kind, it.namespace.orEmpty(), it.name) } }
        .takeIf { it.isNotEmpty() }
        ?.let { ReaderRestart(namespace, name, it) }
  }
}
