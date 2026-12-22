package casa.nerds.lookout.kube

/** The segments of an API path. */
object ApiPath {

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
