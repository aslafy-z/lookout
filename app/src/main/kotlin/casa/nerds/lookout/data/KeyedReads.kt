package casa.nerds.lookout.data

/**
 * The reads kept under a key. Asking for one drops every other that no screen has collected or
 * asked for in [idleMs]; a dropped read asked for again is made anew, on the last value it read
 * ([Resource.hold]) while that is among the [held] last ones, so a page opened again later still
 * shows what it had when the read fails (offline, say). A key [holds] refuses is not kept (what
 * holds secrets). A screen still holding a dropped read keeps a working one.
 */
internal class KeyedReads(private val idleMs: Long = IDLE, private val clock: () -> Long = System::currentTimeMillis, held: Int = HELD, private val holds: (String) -> Boolean = { true }) {
  private class Entry(val resource: Resource<*>, var askedAt: Long)

  private val entries = HashMap<String, Entry>()

  /** The last values of the reads dropped, by key. */
  private val kept = Held<String, Loaded<*>>(held)

  val size: Int
    get() = synchronized(entries) { entries.size }

  /** The read kept under [key], made with [create] when none is. */
  @Suppress("UNCHECKED_CAST")
  fun <T> get(key: String, create: () -> Resource<T>): Resource<T> =
    synchronized(entries) {
      val now = clock()
      val each = entries.entries.iterator()
      while (each.hasNext()) {
        val (k, entry) = each.next()
        if (k == key || entry.resource.idleSince.let { it == null || now - maxOf(it, entry.askedAt) < idleMs }) continue
        entry.resource.last.value.takeIf { it.value != null && holds(k) }?.let { kept.keep(k, it, it.fetchedAt) }
        each.remove()
      }
      val entry = entries.getOrPut(key) { Entry(create().also { read -> kept.take(key)?.let { read.hold(it.value as Loaded<T>) } }, now) }
      entry.askedAt = now
      entry.resource as Resource<T>
    }

  /** The reads kept under a key [matches] accepts. */
  fun matching(matches: (String) -> Boolean): List<Resource<*>> = synchronized(entries) { entries.filterKeys(matches).values.map { it.resource } }

  /** Forgets the values of the reads kept or dropped under a key [matches] accepts; one a screen shows is read again. */
  fun forget(matches: (String) -> Boolean) {
    kept.forget(matches)
    matching(matches).forEach { it.clear() }
  }

  /** Forgets the last values of the reads dropped: a cleared cache opens nothing on them. */
  fun forgetHeld() = kept.clear()

  companion object {
    const val IDLE = 10 * 60_000L

    /** How many dropped reads keep their last value. */
    const val HELD = 64
  }
}
