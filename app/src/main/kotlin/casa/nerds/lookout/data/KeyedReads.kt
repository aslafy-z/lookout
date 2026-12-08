package casa.nerds.lookout.data

/**
 * The reads kept under a key. Asking for one drops every other that no screen has collected or
 * asked for in [idleMs]; a dropped read asked for again is made anew, without its last value.
 * A screen still holding a dropped read keeps a working one.
 */
internal class KeyedReads(private val idleMs: Long = IDLE, private val clock: () -> Long = System::currentTimeMillis) {
  private class Entry(val resource: Resource<*>, var askedAt: Long)

  private val entries = HashMap<String, Entry>()

  val size: Int
    get() = synchronized(entries) { entries.size }

  /** The read kept under [key], made with [create] when none is. */
  @Suppress("UNCHECKED_CAST")
  fun <T> get(key: String, create: () -> Resource<T>): Resource<T> =
    synchronized(entries) {
      val now = clock()
      entries.entries.removeAll { (k, entry) -> k != key && entry.resource.idleSince.let { it != null && now - maxOf(it, entry.askedAt) >= idleMs } }
      val entry = entries.getOrPut(key) { Entry(create(), now) }
      entry.askedAt = now
      entry.resource as Resource<T>
    }

  /** The reads kept under a key [matches] accepts. */
  fun matching(matches: (String) -> Boolean): List<Resource<*>> = synchronized(entries) { entries.filterKeys(matches).values.map { it.resource } }

  companion object {
    const val IDLE = 10 * 60_000L
  }
}
