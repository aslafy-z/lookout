package casa.nerds.lookout.update

import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Reads the releases of the Lookout repository. Edge costs one plain download; stable adds one
 * anonymous GitHub API call (60 an hour per address) to find the newest tag.
 */
class UpdateClient(
  private val http: OkHttpClient,
  private val downloads: String = "https://github.com/aslafy-z/lookout/releases/download",
  private val api: String = "https://api.github.com/repos/aslafy-z/lookout",
) {
  /** The newest release of [channel], or null when the channel has none yet. */
  suspend fun latest(channel: Channel): ReleaseManifest? =
    withContext(Dispatchers.IO) {
      val tag =
        when (channel) {
          Channel.EDGE -> "edge"
          Channel.STABLE -> fetch("$api/releases?per_page=100", "GitHub's release list")?.let(::newestStableTag) ?: return@withContext null
        }
      val text = fetch("$downloads/$tag/version.json", "version.json of release $tag") ?: throw UpdateException("Release $tag has no version.json")
      ReleaseManifest.parse(text, channel)
    }

  /**
   * Downloads the APK of [release] to [into] and checks it against the manifest's size and
   * SHA-256. A file that does not match is deleted.
   */
  suspend fun download(release: ReleaseManifest, into: File, onProgress: (Float) -> Unit) =
    withContext(Dispatchers.IO) {
      val part = File(into.parentFile, into.name + ".part")
      try {
        http.newCall(Request.Builder().url("$downloads/${release.tag}/${release.apk}").build()).execute().use { response ->
          if (response.code == 404) throw ReleaseGone("${release.apk} is no longer on GitHub")
          if (!response.isSuccessful) throw UpdateException("Downloading ${release.apk} failed: HTTP ${response.code}")
          var written = 0L
          val hash =
            part.outputStream().use { out ->
              copyHashing(response.body.byteStream()) { buffer, count ->
                ensureActive()
                written += count
                if (written > release.size) throw UpdateException("${release.apk} is larger than its release says")
                out.write(buffer, 0, count)
                onProgress(written.toFloat() / release.size)
              }
            }
          if (written != release.size || hash != release.sha256) throw UpdateException("${release.apk} does not match its SHA-256, so it was dropped")
        }
        if (!part.renameTo(into)) throw UpdateException("Cannot store ${release.apk}")
      } catch (e: IOException) {
        throw UpdateException("Downloading ${release.apk} failed: ${e.message ?: e::class.simpleName}")
      } finally {
        part.delete()
      }
    }

  /** The body at [url], or null when it does not exist. */
  private fun fetch(url: String, what: String): String? =
    try {
      http.newCall(Request.Builder().url(url).build()).execute().use { response ->
        when {
          response.isSuccessful -> response.body.string()
          response.code == 404 -> null
          response.code == 403 || response.code == 429 -> throw UpdateException("GitHub refused the request (rate limit): try again in an hour")
          else -> throw UpdateException("Reading $what failed: HTTP ${response.code}")
        }
      }
    } catch (e: IOException) {
      throw UpdateException("Reading $what failed: ${e.message ?: e::class.simpleName}")
    }
}
