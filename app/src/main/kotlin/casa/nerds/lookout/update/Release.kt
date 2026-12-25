package casa.nerds.lookout.update

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** A line of releases a build follows. A build only updates to releases of its own channel. */
enum class Channel(val id: String, val manifest: String) {
  /**
   * The `edge` release, rebuilt from each push to main: Lookout Edge reads `lookout-edge.json`. Its
   * `version.json` describes an edge build of the regular app, for the builds that followed edge
   * before it became an app of its own.
   */
  EDGE("edge", "lookout-edge.json"),

  /** Releases tagged `vX.Y.Z`. */
  STABLE("stable", "version.json");

  companion object {
    /** The channel a build belongs to, from its versionName; null for a local build, which follows none. */
    fun of(versionName: String?): Channel? =
      when {
        versionName == null -> null
        versionName.startsWith("edge-") -> EDGE
        SemVer.parse(versionName) != null -> STABLE
        else -> null
      }
  }
}

/**
 * Whether [installer], the package that installed the app, is a sideload: adb (no installer, or
 * the shell), a system package installer opened on an APK file, or the app updating itself.
 * Anything else is taken for an app store, which then owns the updates.
 */
fun isSideload(installer: String?, self: String): Boolean =
  installer == null || installer == self || installer == "com.android.shell" || installer.endsWith(".packageinstaller")

/** A tagged release's version: `1.2.3`, or its tag `v1.2.3`. */
data class SemVer(val major: Int, val minor: Int, val patch: Int) : Comparable<SemVer> {
  override fun compareTo(other: SemVer): Int = compareValuesBy(this, other, SemVer::major, SemVer::minor, SemVer::patch)

  companion object {
    private val FORMAT = Regex("""v?(\d{1,6})\.(\d{1,6})\.(\d{1,6})""")

    fun parse(text: String): SemVer? = FORMAT.matchEntire(text)?.destructured?.let { (major, minor, patch) -> SemVer(major.toInt(), minor.toInt(), patch.toInt()) }
  }
}

/** The manifest ([Channel.manifest]) the release workflow publishes next to each APK. */
@Serializable
data class ReleaseManifest(
  /** Counts builds across both channels: a higher code was built later and installs over a lower one. */
  val versionCode: Long,
  val versionName: String,
  val channel: String,
  /** The APK's asset name in the same release. */
  val apk: String,
  val sha256: String,
  val size: Long,
  /** The application id of the APK; absent from releases made before edge became an app of its own. */
  val id: String? = null,
  /** The last changes brought to main ([ReleaseChange.list]), kept as they came: a list that does not read costs the update nothing. */
  val changes: JsonElement? = null,
) {
  /** The release tag the assets are downloaded from. */
  val tag: String
    get() = if (channel == Channel.EDGE.id) "edge" else "v$versionName"

  fun isNewerThan(installedCode: Long): Boolean = versionCode > installedCode

  fun encode(): String = json.encodeToString(serializer(), this)

  companion object {
    private val json = Json { ignoreUnknownKeys = true }
    private val APK_NAME = Regex("""[A-Za-z0-9][A-Za-z0-9._-]*\.apk""")
    private val SHA256 = Regex("""[0-9a-f]{64}""")

    /**
     * Reads a manifest published on [channel]. Its fields name a file to fetch and install, so
     * anything off is refused, an APK of another app than [appId] too.
     */
    fun parse(text: String, channel: Channel, appId: String? = null): ReleaseManifest {
      val manifest =
        try {
          json.decodeFromString(serializer(), text)
        } catch (e: SerializationException) {
          throw UpdateException(txt(R.string.update_manifest_unreadable))
        }
      val valid =
        manifest.channel == channel.id &&
          Channel.of(manifest.versionName) == channel &&
          manifest.versionCode > 0 &&
          manifest.size > 0 &&
          APK_NAME.matches(manifest.apk) &&
          SHA256.matches(manifest.sha256) &&
          (manifest.id == null || appId == null || manifest.id == appId)
      if (!valid) throw UpdateException(txt(R.string.update_manifest_invalid, channel.id))
      return manifest
    }
  }
}

/** A failed check, download or install, with a sentence fit to show. */
open class UpdateException(txt: Txt) : TxtException(txt)

/** What failed in the last [step] of the updater, in [words] fit to show; [blocked] when the phone refused the install. */
data class UpdateError(val step: Step, val words: String, val blocked: BlockedInstall? = null) {
  enum class Step {
    CHECK,
    DOWNLOAD,
    INSTALL,
  }
}

/** The APK a release named is no longer on GitHub: a newer build replaced it since the check. */
class ReleaseGone(txt: Txt) : UpdateException(txt)

@Serializable
private data class GithubRelease(@SerialName("tag_name") val tag: String, val draft: Boolean = false, val prerelease: Boolean = false)

private val githubJson = Json { ignoreUnknownKeys = true }

/** The highest `vX.Y.Z` tag among the published releases GitHub lists in [releasesJson], or null when there is none. */
fun newestStableTag(releasesJson: String): String? {
  val releases =
    try {
      githubJson.decodeFromString<List<GithubRelease>>(releasesJson)
    } catch (e: SerializationException) {
      throw UpdateException(txt(R.string.update_list_unreadable))
    }
  return releases
    .filter { !it.draft && !it.prerelease && it.tag.startsWith("v") }
    .mapNotNull { release -> SemVer.parse(release.tag)?.let { it to release.tag } }
    .maxByOrNull { it.first }
    ?.second
}

/** Copies [input] to [sink] and returns the SHA-256 of what went through, in lowercase hex. */
fun copyHashing(input: InputStream, sink: (ByteArray, Int) -> Unit): String {
  val digest = MessageDigest.getInstance("SHA-256")
  val buffer = ByteArray(64 * 1024)
  while (true) {
    val read = input.read(buffer)
    if (read < 0) break
    digest.update(buffer, 0, read)
    sink(buffer, read)
  }
  return digest.digest().joinToString("") { "%02x".format(it) }
}
