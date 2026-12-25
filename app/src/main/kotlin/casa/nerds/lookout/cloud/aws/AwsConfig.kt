package casa.nerds.lookout.cloud.aws

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import kotlinx.serialization.Serializable

/**
 * The profiles of the AWS CLI's shared files, `~/.aws/config` and `~/.aws/credentials`, with
 * the settings an EKS sign-in uses and nothing else. [profiles] and [ssoSessions] come from the
 * config file, access keys written there among the settings of their profile; [credentials]
 * (access keys) from the credentials file. [hasConfig] and [hasCredentials] say which files it
 * holds, so a file imported on its own replaces only its part. It never prints a value.
 */
@Serializable
data class AwsConfig(
  val profiles: Map<String, Map<String, String>> = emptyMap(),
  val ssoSessions: Map<String, Map<String, String>> = emptyMap(),
  val credentials: Map<String, Map<String, String>> = emptyMap(),
  val hasConfig: Boolean = false,
  val hasCredentials: Boolean = false,
) {
  /** Every profile name, from both files. */
  val names: List<String>
    get() = (profiles.keys + credentials.keys).distinct()

  /** The profiles that hold an access key. */
  val withKeys: List<String>
    get() = names.filter { keys(it) != null }

  /** This import put over [stored]: each file it holds replaces that file's part, the other part stays. */
  fun over(stored: AwsConfig?): AwsConfig {
    if (stored == null) return this
    return AwsConfig(
      profiles = if (hasConfig) profiles else stored.profiles,
      ssoSessions = if (hasConfig) ssoSessions else stored.ssoSessions,
      // Without a credentials file in either, what is stored there was read from an older config file.
      credentials = if (hasCredentials) credentials else if (stored.hasCredentials) stored.credentials else emptyMap(),
      hasConfig = hasConfig || stored.hasConfig,
      hasCredentials = hasCredentials || stored.hasCredentials,
    )
  }

  /**
   * How profile [name] signs in, as the AWS CLI reads it (a role first, then IAM Identity
   * Center, then an access key), or null when no imported file has it. [clusterRegion] is the
   * region the kubeconfig gives, which wins over the profile's; [extraRole] the role of
   * `--role-arn`, assumed on top of what the profile gives.
   */
  fun way(name: String, clusterRegion: String? = null, extraRole: String? = null): AwsWay? {
    if (name !in names) return null
    val settings = settings(name)
    val region = clusterRegion ?: settings["region"]
    val role = settings["role_arn"]
    if (role != null) {
      if (extraRole != null && extraRole != role) return AwsWay.Unusable(name, txt(R.string.aws_profile_two_roles, name, extraRole))
      return assumed(name, settings, role, region)
    }
    return base(name, settings, region, extraRole)
  }

  /** A profile that assumes [role] with the credentials of its source. */
  private fun assumed(name: String, settings: Map<String, String>, role: String, region: String?): AwsWay {
    settings["credential_source"]?.let { return AwsWay.Unusable(name, txt(R.string.aws_profile_credential_source, name, it)) }
    settings["web_identity_token_file"]?.let { return AwsWay.Unusable(name, txt(R.string.aws_profile_web_identity, name)) }
    val source = settings["source_profile"] ?: return AwsWay.Unusable(name, txt(R.string.aws_profile_role_no_source, name))
    val externalId = settings["external_id"]
    val mfa = settings["mfa_serial"]
    // A profile may name itself as its source: its own access key assumes its role.
    if (source == name) return asked(keys(name)?.let { AwsWay.Keys(name, it, role, region) } ?: missingKeys(name, name, role, region), externalId, mfa)
    if (source !in names) return AwsWay.Unusable(name, txt(R.string.aws_profile_source_missing, name, source))
    val sourceSettings = settings(source)
    sourceSettings["role_arn"]?.let { return AwsWay.Unusable(name, txt(R.string.aws_profile_role_chain, name, source)) }
    val sourceRegion = region ?: sourceSettings["region"]
    // The way is the asked profile's, whatever its source.
    return when (val from = asked(base(source, sourceSettings, sourceRegion, role), externalId, mfa)) {
      is AwsWay.Unusable -> from.copy(profile = name)
      is AwsWay.Sso -> if (mfa == null) from.copy(profile = name) else AwsWay.Unusable(name, txt(R.string.aws_profile_mfa_sso, name, source))
      is AwsWay.Keys -> from.copy(profile = name)
      is AwsWay.MissingKeys -> from.copy(profile = name)
    }
  }

  /** [way] with what its role asks for: the [externalId] of who set it up, and a code of the MFA device [mfa] of the key's user. */
  private fun asked(way: AwsWay, externalId: String?, mfa: String?): AwsWay =
    when (way) {
      is AwsWay.Unusable -> way
      is AwsWay.Sso -> way.copy(externalId = externalId)
      // AWS takes a code with a lasting key only; a temporary one may hold what a code gave.
      is AwsWay.Keys -> way.copy(externalId = externalId, mfaSerial = mfa.takeIf { way.keys.sessionToken == null })
      is AwsWay.MissingKeys -> way.copy(externalId = externalId, mfaSerial = mfa)
    }

  /** A profile's own credentials, with [role] assumed on top when there is one. */
  private fun base(name: String, settings: Map<String, String>, region: String?, role: String?): AwsWay {
    settings["web_identity_token_file"]?.let { return AwsWay.Unusable(name, txt(R.string.aws_profile_web_identity, name)) }
    sso(name, settings, region, role)?.let { return it }
    keys(name)?.let { return AwsWay.Keys(name, it, role, region) }
    settings["credential_process"]?.let { return AwsWay.Unusable(name, txt(R.string.aws_profile_process, name)) }
    settings["login_session"]?.let { return AwsWay.Unusable(name, txt(R.string.aws_profile_login, name)) }
    return missingKeys(name, name, role, region)
  }

  /**
   * IAM Identity Center of a profile, from its own `sso_*` settings or those of its
   * `sso-session`, or why it cannot be used; null when the profile has none.
   */
  private fun sso(name: String, settings: Map<String, String>, region: String?, role: String?): AwsWay? {
    val session = settings["sso_session"]
    val legacy = settings["sso_start_url"]
    if (session == null && legacy == null) return null
    val from =
      if (session != null) ssoSessions[session] ?: return AwsWay.Unusable(name, txt(R.string.aws_profile_sso_session_missing, name, session))
      else settings
    val start = from["sso_start_url"]
    val ssoRegion = from["sso_region"]
    val account = settings["sso_account_id"]
    val roleName = settings["sso_role_name"]
    if (start == null || ssoRegion == null) return AwsWay.Unusable(name, txt(R.string.aws_profile_sso_incomplete, name))
    if (account == null || roleName == null) return AwsWay.Unusable(name, txt(R.string.aws_profile_sso_no_role, name))
    return AwsWay.Sso(name, start, ssoRegion, account, roleName, region, role)
  }

  private fun missingKeys(name: String, keysProfile: String, role: String?, region: String?): AwsWay =
    if (hasCredentials) AwsWay.Unusable(name, txt(R.string.aws_profile_nothing, keysProfile)) else AwsWay.MissingKeys(name, keysProfile, role, region)

  /** The access key of a profile: from the credentials file first, as the AWS CLI reads it. */
  private fun keys(name: String): AwsKeys? = key(credentials[name]) ?: key(profiles[name])

  private fun key(from: Map<String, String>?): AwsKeys? {
    val id = from?.get("aws_access_key_id") ?: return null
    val secret = from["aws_secret_access_key"] ?: return null
    return AwsKeys(id, secret, from["aws_session_token"])
  }

  /** The settings of a profile in the config file. */
  private fun settings(name: String): Map<String, String> = profiles[name].orEmpty()

  override fun toString() = "AwsConfig(${profiles.size} profiles, ${withKeys.size} with keys)"

  companion object {
    /**
     * The line that starts the credentials file in a text that holds both files, as
     * `scripts/lookout-qr.sh` sends them: the config file above it, the credentials file under.
     */
    const val CREDENTIALS_MARK = "#lookout:aws-credentials"

    /** The settings of a profile and of an `sso-session` that Lookout reads; the rest of the files is left out. */
    private val CONFIG_KEYS =
      setOf(
        "region",
        "sso_session",
        "sso_start_url",
        "sso_region",
        "sso_account_id",
        "sso_role_name",
        "role_arn",
        "source_profile",
        "credential_source",
        "credential_process",
        "login_session",
        "web_identity_token_file",
        "mfa_serial",
        "external_id",
      )
    private val KEY_NAMES = setOf("aws_access_key_id", "aws_secret_access_key", "aws_session_token")

    /**
     * Reads a config file, a credentials file, or both in one text split by [CREDENTIALS_MARK].
     * A text without the mark is a credentials file when its sections are bare profile names and
     * one holds an access key, as in `~/.aws/credentials`; otherwise a config file. Lines that
     * are neither a section, a setting, a comment nor the continuation of a setting are skipped,
     * and their numbers returned.
     */
    fun parse(text: String): AwsImport {
      val lines = text.replace("\r\n", "\n").removePrefix("﻿").split('\n')
      val mark = lines.indexOfFirst { it.trim() == CREDENTIALS_MARK }
      return if (mark >= 0) {
        val config = Ini.read(lines.subList(0, mark), 1)
        val credentials = Ini.read(lines.subList(mark + 1, lines.size), mark + 2)
        AwsImport(merge(config, credentials), config.skipped + credentials.skipped)
      } else {
        val ini = Ini.read(lines, 1)
        AwsImport(if (isCredentials(ini)) merge(null, ini) else merge(ini, null), ini.skipped)
      }
    }

    /** Whether a text holds an AWS config or credentials file, read from its section names and settings. */
    fun looksLike(text: String): Boolean = SECTION.containsMatchIn(text) || ANY_SECTION.find(text)?.let { KEY_LINE.find(text, it.range.last + 1) } != null

    // Any app may share the text they read: each stays on one line, so the time they take grows with the text and no faster.
    // A space is any but a line's end: a file copied from a page may be indented with no-break spaces.
    private val SECTION = Regex("""^[^\S\r\n]*\[[^\S\r\n]*(?:default[^\S\r\n]*|(?:profile|sso-session)[^\S\r\n][^\]\r\n]*)][^\S\r\n]*(?:[#;].*)?$""", RegexOption.MULTILINE)
    private val ANY_SECTION = Regex("""^[^\S\r\n]*\[[^\]\r\n]+][^\S\r\n]*(?:[#;].*)?$""", RegexOption.MULTILINE)
    private val KEY_LINE = Regex("""^[^\S\r\n]*aws_access_key_id[^\S\r\n]*[=:]""", setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE))

    private fun isCredentials(ini: Ini): Boolean =
      ini.sections.keys.none { it.startsWith("profile ") || it.startsWith("sso-session ") || it.startsWith("services ") } &&
        ini.sections.values.any { "aws_access_key_id" in it }

    private fun merge(config: Ini?, credentials: Ini?): AwsConfig {
      val profiles = mutableMapOf<String, Map<String, String>>()
      val sessions = mutableMapOf<String, Map<String, String>>()
      val keys = mutableMapOf<String, Map<String, String>>()
      config?.sections?.forEach { (section, values) ->
        val profile = if (section == "default") "default" else Ini.named(section, "profile")
        val session = Ini.named(section, "sso-session")
        when {
          // The AWS CLI also takes an access key written in the config file.
          profile != null -> profiles[profile] = values.filterKeys { it in CONFIG_KEYS || it in KEY_NAMES }
          session != null -> sessions[session] = values.filterKeys { it in CONFIG_KEYS }
        }
      }
      credentials?.sections?.forEach { (section, values) -> values.filterKeys { it in KEY_NAMES }.takeIf { it.isNotEmpty() }?.let { keys[section] = it } }
      return AwsConfig(profiles, sessions, keys, hasConfig = config != null, hasCredentials = credentials != null)
    }
  }
}

/** What [AwsConfig.parse] read, and the numbers of the lines it [skipped]. */
data class AwsImport(val config: AwsConfig, val skipped: List<Int>)

/** An access key of a profile; never printed. */
data class AwsKeys(val accessKeyId: String, val secretAccessKey: String, val sessionToken: String?) {
  override fun toString() = "AwsKeys(<redacted>)"
}

/** How an imported profile signs in, for the sheet to start with. [profile] is the one the kubeconfig names. */
sealed interface AwsWay {
  val profile: String

  /** IAM Identity Center, then [roleArn] assumed with its credentials when there is one, with the [externalId] it asks for. */
  data class Sso(
    override val profile: String,
    val startUrl: String,
    val ssoRegion: String,
    val accountId: String,
    val roleName: String,
    val region: String?,
    val roleArn: String?,
    val externalId: String? = null,
  ) : AwsWay

  /** An access key, then [roleArn] assumed with it when there is one, with the [externalId] and a code of the MFA device [mfaSerial] it asks for. */
  data class Keys(override val profile: String, val keys: AwsKeys, val roleArn: String?, val region: String?, val externalId: String? = null, val mfaSerial: String? = null) : AwsWay {
    override fun toString() = "Keys(profile=$profile, <redacted>)"
  }

  /** An access key that is in the credentials file of [keysProfile], which was not imported; [roleArn] is assumed with it, as [Keys] does. */
  data class MissingKeys(override val profile: String, val keysProfile: String, val roleArn: String?, val region: String?, val externalId: String? = null, val mfaSerial: String? = null) : AwsWay

  /** A way Lookout cannot take on a phone, and [why]. */
  data class Unusable(override val profile: String, val why: Txt) : AwsWay
}

/**
 * The INI dialect of the AWS CLI (Python's configparser): `[section]` headers, `key = value` or
 * `key: value`, comments on their own line after `#` or `;`, and lines indented under a setting
 * that continue it (nested settings such as `s3 =`, which Lookout does not read). Keys are
 * lowercased; a comment after a value, past a space, or after a section is dropped. A section
 * that shows twice adds to the first. The settings under a section that cannot be read are
 * skipped with it: they belong to no other profile.
 */
internal class Ini private constructor(val sections: Map<String, Map<String, String>>, val skipped: List<Int>) {
  companion object {
    fun read(lines: List<String>, firstLine: Int): Ini {
      val sections = linkedMapOf<String, MutableMap<String, String>>()
      val skipped = mutableListOf<Int>()
      var current: MutableMap<String, String>? = null
      // The indent of the last setting, while lines indented further continue it.
      var settingIndent = -1
      lines.forEachIndexed { i, raw ->
        val line = raw.trimEnd()
        val trimmed = line.trimStart()
        val indent = line.length - trimmed.length
        when {
          trimmed.isEmpty() -> Unit
          trimmed.startsWith("#") || trimmed.startsWith(";") -> Unit
          settingIndent >= 0 && indent > settingIndent -> Unit
          trimmed.startsWith("[") -> {
            val name = INLINE_COMMENT.replace(trimmed, "").drop(1).substringBeforeLast(']', "").trim().replace(Regex("""\s+"""), " ")
            if (name.isEmpty()) skipped += firstLine + i
            current = if (name.isEmpty()) null else sections.getOrPut(name) { linkedMapOf() }
            settingIndent = -1
          }
          else -> {
            val at = trimmed.indexOfFirst { it == '=' || it == ':' }
            val section = current
            if (at <= 0 || section == null) {
              skipped += firstLine + i
              settingIndent = -1
            } else {
              val key = trimmed.substring(0, at).trim().lowercase()
              val value = INLINE_COMMENT.replace(trimmed.substring(at + 1), "").trim()
              if (value.isNotEmpty()) section[key] = value else section.remove(key)
              settingIndent = indent
            }
          }
        }
      }
      return Ini(sections, skipped)
    }

    /** The name after [prefix] in a section header such as `profile dev`, or null for another kind of section. */
    fun named(section: String, prefix: String): String? = section.takeIf { it.startsWith("$prefix ") }?.removePrefix("$prefix ")?.trim()?.let(::unquoted)?.takeIf { it.isNotEmpty() }

    /** The AWS CLI writes a name that holds a space in quotes, in the config file only. */
    private fun unquoted(name: String): String = if (name.length > 1 && name.first() == name.last() && name.first() in "'\"") name.substring(1, name.length - 1) else name

    private val INLINE_COMMENT = Regex("""\s+[#;].*$""")
  }
}
