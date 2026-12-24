package casa.nerds.lookout.kube

/**
 * An image reference split as a registry reads it: [name] is the repository as written (its
 * registry and port included, Docker Hub's never added), [tag] and [digest] when the reference
 * names them. A colon before the last slash belongs to a registry's port, not to a tag.
 */
data class ImageRef(val name: String, val tag: String?, val digest: String?) {
  /** `name:tag`, when a tag names it. */
  val tagged: String?
    get() = tag?.let { "$name:$it" }

  /** `name@digest`, when a digest pins it. */
  val pinned: String?
    get() = digest?.let { "$name@$it" }

  /** What to search for to find who runs it: with a slash, so that no name (`node`) reads as a filter. */
  val search: String
    get() = (if ('/' in name) name else "library/$name") + (tag?.let { ":$it" } ?: digest?.let { "@$it" }).orEmpty()

  /** The same image at [digest] (the one a pod's runtime reports) when the reference pins none of its own. */
  fun at(digest: String?): ImageRef = if (this.digest != null || digest == null) this else copy(digest = digest)

  companion object {
    fun parse(reference: String): ImageRef {
      val ref = reference.trim()
      val at = ref.indexOf('@')
      val named = if (at >= 0) ref.substring(0, at) else ref
      val digest = if (at >= 0) ref.substring(at + 1).ifEmpty { null } else null
      val colon = named.lastIndexOf(':')
      if (colon <= named.lastIndexOf('/')) return ImageRef(named, null, digest)
      return ImageRef(named.substring(0, colon), named.substring(colon + 1).ifEmpty { null }, digest)
    }
  }
}
