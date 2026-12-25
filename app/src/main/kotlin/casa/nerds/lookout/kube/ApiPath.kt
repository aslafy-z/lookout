package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.TxtIOException
import casa.nerds.lookout.text.txt
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/** A [path] with a name no object can have in it, which would lead elsewhere than it reads: nothing is asked. */
class ApiPathException(path: String) : TxtIOException(txt(R.string.api_path_refused, path))

/** The segments of an API path, and the address it makes. */
object ApiPath {
  private val ENCODED = Regex("%([0-9A-Fa-f]{2})")

  /**
   * The address of [path], with its query, on [server]: every request to an API server is built
   * here. What an object holds may be anything, and a URL gives some of it a meaning: a `.` or
   * `..` segment, written or encoded, leads to another object, and a `#` cuts off the query,
   * the `dryRun` of a check with it. Such a path is refused ([ApiPathException]).
   */
  fun url(server: String, path: String): HttpUrl {
    // As the URL is read: white space is dropped, inside an encoded character too, and a backslash is a slash.
    val segments = ENCODED.replace(path.substringBefore('?').filter { it > ' ' }) { it.groupValues[1].toInt(16).toChar().toString() }.filter { it > ' ' }.split('/', '\\')
    if ('#' in path || segments.any { it == "." || it == ".." }) throw ApiPathException(path)
    return (server + path).toHttpUrl()
  }

  /**
   * [name] as one segment of a path, whatever it holds: a name read from an object or a link
   * never reaches past the object it names. No object is named `.` or `..`; as segments they
   * would name the parent path even percent-encoded, so their percent signs are encoded too and
   * the API server finds nothing.
   */
  fun segment(name: String): String =
    if (name == "." || name == "..") name.replace(".", "%252E")
    else
      name.toByteArray().joinToString("") { b ->
        val c = b.toInt().toChar()
        if (b >= 0 && (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "-._~@:")) c.toString() else "%%%02X".format(b.toInt() and 0xFF)
      }
}
