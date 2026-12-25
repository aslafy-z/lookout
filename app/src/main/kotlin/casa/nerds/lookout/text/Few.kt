package casa.nerds.lookout.text

/** The first [most] of [names], and how many more there are, the [unnamed] ones that a source only counts included: "a, b +2". */
fun few(names: List<String>, most: Int = names.size, unnamed: Int = 0): String {
  val more = (names.size - most).coerceAtLeast(0) + unnamed
  return names.take(most).joinToString() + if (more > 0) " +$more" else ""
}
