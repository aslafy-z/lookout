package casa.nerds.lookout.page

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ImageRef
import casa.nerds.lookout.kube.YamlWrite
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The forms one thing copies in, each named for its menu and its confirmation. */
object Copies {

  /** An image: its name, then with its tag and with its digest when it has them, then the digest alone. */
  fun image(ref: ImageRef): List<PageCopy> =
    listOfNotNull(
      PageCopy(txt(R.string.copy_image_name), ref.name),
      ref.tagged?.let { PageCopy(txt(R.string.copy_image_tagged), it) },
      ref.pinned?.let { PageCopy(txt(R.string.copy_image_pinned), it) },
      ref.digest?.let { PageCopy(txt(R.string.copy_digest), it) },
    )

  /** A key and its value (a label, an annotation, a ConfigMap's data): the value, the key, `key=value` and `key: value`. */
  fun keyValue(key: String, value: String): List<PageCopy> =
    listOf(
      PageCopy(txt(R.string.copy_value), value),
      PageCopy(txt(R.string.copy_key), key),
      PageCopy(txt(R.string.copy_pair), "$key=$value"),
      PageCopy(txt(R.string.copy_yaml_pair), yaml(key, value)),
    )

  /** `key: value` as YAML that reads back the same string: quoted where it must be, a literal block for several lines. */
  fun yaml(key: String, value: String): String = YamlWrite.text(JsonObject(mapOf(key to JsonPrimitive(value)))).removeSuffix("\n")
}
