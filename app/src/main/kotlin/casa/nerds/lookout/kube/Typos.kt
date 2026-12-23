package casa.nerds.lookout.kube

/**
 * Finds [word], lower case, in names where it was typed with a mistake: a letter wrong, missing
 * or too many, or two swapped. One mistake is let through from 4 letters, two from 8. A match
 * starts where a word of the name does and may end inside one, as while typing. A digit is never
 * a mistake: `worker-9` is not `worker-1`, nor an address another.
 *
 * One instance goes over all the names of a search: its cost is the length of the word times that
 * of the name, on arrays made once.
 */
class Typos(private val word: String) {
  /** How many mistakes are let through; 0 finds nothing. */
  val allowed: Int = if (word.none(Char::isLetter) || word.length < 4) 0 else if (word.length < 8) 1 else 2

  /** Where the word is in a name, with how many mistakes, and whether it ends with a word of the name. */
  data class Match(val range: IntRange, val edits: Int, val whole: Boolean)

  // The edits to turn the first i letters into what ends at a place of the name, for this place and the two before, and where each started.
  private var now = IntArray(word.length + 1)
  private var before = IntArray(word.length + 1)
  private var earlier = IntArray(word.length + 1)
  private var nowFrom = IntArray(word.length + 1)
  private var beforeFrom = IntArray(word.length + 1)
  private var earlierFrom = IntArray(word.length + 1)

  /** The closest match in [name], lower case; null when none is close enough. */
  fun find(name: String): Match? {
    if (allowed == 0) return null
    var best: Match? = null
    open(name, 0, now, nowFrom)
    for (at in 1..name.length) {
      val spare = earlier
      val spareFrom = earlierFrom
      earlier = before
      earlierFrom = beforeFrom
      before = now
      beforeFrom = nowFrom
      now = spare
      nowFrom = spareFrom
      open(name, at, now, nowFrom)
      val c = name[at - 1]
      for (i in 1..word.length) {
        val w = word[i - 1]
        take(i, before[i - 1] + if (w == c) 0 else if (w.isDigit() || c.isDigit()) FAR else 1, beforeFrom[i - 1])
        take(i, before[i] + 1, beforeFrom[i])
        take(i, now[i - 1] + if (w.isDigit()) FAR else 1, nowFrom[i - 1])
        if (i > 1 && at > 1 && w == name[at - 2] && word[i - 2] == c && !w.isDigit() && !c.isDigit()) take(i, earlier[i - 2] + 1, earlierFrom[i - 2])
      }
      val edits = now[word.length]
      if (edits > allowed) continue
      val whole = at == name.length || !name[at].isLetterOrDigit()
      val b = best
      if (b == null || edits < b.edits || edits == b.edits && whole && !b.whole) best = Match(nowFrom[word.length] until at, edits, whole)
    }
    return best
  }

  /** A match may start at [at] where a word of [name] does; the rest is worked out from the places before. */
  private fun open(name: String, at: Int, edits: IntArray, from: IntArray) {
    edits.fill(FAR)
    if (at < name.length && name[at].isLetterOrDigit() && (at == 0 || !name[at - 1].isLetterOrDigit())) edits[0] = 0
    from[0] = at
    if (at == 0) for (i in 1..word.length) {
      edits[i] = minOf(FAR, edits[i - 1] + if (word[i - 1].isDigit()) FAR else 1)
      from[i] = 0
    }
  }

  private fun take(i: Int, edits: Int, from: Int) {
    if (edits >= now[i]) return
    now[i] = edits
    nowFrom[i] = from
  }

  private companion object {
    /** More edits than any word has, and few enough to be added up. */
    const val FAR = 1_000
  }
}
