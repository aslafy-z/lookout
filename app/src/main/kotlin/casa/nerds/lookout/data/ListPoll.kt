package casa.nerds.lookout.data

/**
 * How often a list read whole is read again, by how many objects it last held: one of thousands
 * is megabytes to fetch and to parse at each read.
 */
object ListPoll {
  /** Pods, as table lines of about 3 kB with their metadata. */
  const val PODS = 2_000

  /** Argo CD Applications, whole, each with the state of every resource it manages. */
  const val APPS = 100

  /** [Resource.POLL] under [large] objects, twice that from there, four times it from two and a half times as many. */
  fun of(size: Int?, large: Int): Long =
    when {
      size == null || size < large -> Resource.POLL
      size < large * 5 / 2 -> 2 * Resource.POLL
      else -> 4 * Resource.POLL
    }
}
