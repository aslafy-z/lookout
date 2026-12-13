package casa.nerds.lookout.store

/**
 * The colors a person can give a cluster, to tell it apart without reading its name: the status
 * bar and a line on the navigation edge take it while the cluster is in use. A fixed set, so
 * each fill holds white text and stands out from the page in both themes (`ContrastTest`); the
 * fills are tokens of the theme (`LookoutColors.clusterFills`), in this order. [id] is how a
 * color is kept, so the order may change.
 */
enum class ClusterColor(val id: String) {
  RED("red"),
  ORANGE("orange"),
  GREEN("green"),
  BLUE("blue"),
  VIOLET("violet"),
  MAGENTA("magenta");

  companion object {
    fun of(id: String?): ClusterColor? = entries.firstOrNull { it.id == id }
  }
}
