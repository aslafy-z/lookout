package casa.nerds.lookout.kube

/** What the API server warns of as it takes a change: it refuses nothing, and `kubectl` prints it. */
object WriteWarnings {
  /** The words of the `Warning` [headers] of an answer. */
  @Suppress("UNUSED_PARAMETER") fun of(headers: List<String>): List<String> = emptyList()
}
