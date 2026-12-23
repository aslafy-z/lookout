package casa.nerds.lookout.data

/**
 * The last values of what no screen shows any more, by key, at most [max] of them: the one kept
 * or asked for least recently goes first. A page opened again opens on what it held, dated by
 * when it was read, while it reads again, and keeps it when that read fails (offline, say).
 */
class Held<K : Any, V : Any>(private val max: Int) {
  /** [value] as a read gave it at [readAt], wall clock. */
  data class Value<V>(val value: V, val readAt: Long)

  private val values =
    object : LinkedHashMap<K, Value<V>>(16, 0.75f, true) {
      override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Value<V>>?): Boolean = size > max
    }

  val size: Int
    get() = synchronized(values) { values.size }

  operator fun get(key: K): Value<V>? = synchronized(values) { values[key] }

  fun keep(key: K, value: V, readAt: Long) = synchronized(values) { values[key] = Value(value, readAt) }

  /** Forgets what is held under [key], and gives it. */
  fun take(key: K): Value<V>? = synchronized(values) { values.remove(key) }

  /** Forgets what is held under the keys [matches] accepts. */
  fun forget(matches: (K) -> Boolean) = synchronized(values) { val _ = values.keys.removeAll(matches) }

  fun clear() = synchronized(values) { values.clear() }
}
