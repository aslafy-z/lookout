package casa.nerds.lookout.integrations

/** URLs without the login, the query and the fragment they may hold: where a token or a password goes. */
internal object BareUrls {
  private val LOGIN = Regex("""://[^/?#]*@""")
  private val LOGIN_WITHIN = Regex("""://[^\s"'/?#]*@""")
  private val REST_WITHIN = Regex("""(://[^\s"'?#]*)[?#][^\s"']*""")

  /** [value], a field that may be a URL, with templates in it: `https://user:{{ .password }}@host/{{ .key }}?token=abc`. */
  fun field(value: String): String = if ("://" in value) value.replace(LOGIN, "://").substringBefore('?').substringBefore('#') else value

  /** Each URL within [text], which ends at a space or a quote, as the errors of a Go program write it. */
  fun within(text: String): String = text.replace(REST_WITHIN, "$1").replace(LOGIN_WITHIN, "://")
}
