package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.few
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonObject

/** The images a restart does not pull again, for a tag that names whatever was pushed last. */
object ImageKept {
  /** How many images are named, the others counted. */
  private const val NAMED = 2

  /**
   * What keeps the pods of [workload] on the build a machine already holds; null when nothing does.
   * A tag with a digit (`1.27`, `main-3f2a91c`) is read as one build, and a digest is one: only a
   * tag without any (`latest`, `stable`), or none at all, is expected to have moved.
   */
  fun of(workload: JsonObject): Txt? {
    val pod = workload.at("spec", "template", "spec")
    val kept = (pod.list("initContainers") + pod.list("containers")).filter { it.text("imagePullPolicy") in HELD }.mapNotNull { container -> container.text("image")?.takeIf(::moves)?.let { container.text("imagePullPolicy")!! to shown(it) } }
    // Two policies in one pod are rare: the images of the first are told.
    val policy = kept.firstOrNull()?.first ?: return null
    return txt(R.string.write_restart_kept, policy, few(kept.filter { it.first == policy }.map { it.second }.distinct(), NAMED))
  }

  private fun moves(image: String): Boolean = ImageRef.parse(image).let { it.digest == null && it.tag?.none(Char::isDigit) != false }

  /** The last part of [image] with its tag: the registry is on the page. */
  private fun shown(image: String): String = image.substringAfterLast('/')

  private val HELD = setOf("IfNotPresent", "Never")
}
