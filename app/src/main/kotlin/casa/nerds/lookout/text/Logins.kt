package casa.nerds.lookout.text

/** The logins that addresses hold in a text, `postgres://web:s3cret@db`: a fetch that failed repeats the one it was given. */
object Logins {
  /** What stands for a credential wherever Lookout shows that there is one. */
  const val HIDDEN = "<hidden>"

  /**
   * A user with a password, or the token that stands for both: a user's name is shorter. The bucket of
   * a store, `s3://backups@eu-west-1/`, is neither. It ends at the last `@` before the path.
   */
  private val LOGIN = Regex("""(?<=://)(?:[^/\s@]*:[^/\s]+|(?<!\b(?:s3|azblob)://)[^/\s@:]{20,})(?=@)""")

  /** [text] with [HIDDEN] in place of the login of each address. */
  fun hidden(text: String): String = if ("://" in text && '@' in text) text.replace(LOGIN, HIDDEN) else text
}
