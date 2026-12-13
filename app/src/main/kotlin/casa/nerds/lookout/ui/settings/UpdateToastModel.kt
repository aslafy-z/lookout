package casa.nerds.lookout.ui.settings

import casa.nerds.lookout.update.ReleaseManifest
import casa.nerds.lookout.update.UpdateError
import casa.nerds.lookout.update.UpdateState

/** What the update toast shows of the updater's state. */
sealed interface UpdateToastModel {
  val release: ReleaseManifest

  /** The release waits: Update downloads it if needed and installs it. [failure] says why the last download or install did not end. */
  data class Offer(override val release: ReleaseManifest, val failure: String?) : UpdateToastModel

  data class Downloading(override val release: ReleaseManifest, val progress: Float) : UpdateToastModel {
    val percent: Int
      get() = (progress * 100).toInt()
  }

  /** Handed to Android, until its prompt answers. */
  data class Installing(override val release: ReleaseManifest) : UpdateToastModel

  companion object {
    /**
     * The toast for [state], or null when it shows nothing: no newer release, a check running, or
     * the release whose toast was [dismissed]. A failed check is said in Settings only: the
     * release it leaves is still the one offered.
     */
    fun of(state: UpdateState, dismissed: Long, error: UpdateError?): UpdateToastModel? {
      val failure = error?.takeIf { it.step != UpdateError.Step.CHECK && it.blocked?.onToast != false }?.words
      val toast =
        when (state) {
          UpdateState.Idle, UpdateState.Checking -> null
          is UpdateState.Available -> Offer(state.release, failure)
          is UpdateState.Ready -> Offer(state.release, failure)
          is UpdateState.Downloading -> Downloading(state.release, state.progress.coerceIn(0f, 1f))
          is UpdateState.Installing -> Installing(state.release)
        }
      return toast?.takeIf { it.release.versionCode != dismissed }
    }

    /**
     * Whether the Settings gear shows its dot: the release whose toast was [dismissed] is still
     * pending, in whatever step (found, downloading or failed to, downloaded, handed to Android).
     */
    fun gearDot(state: UpdateState, dismissed: Long): Boolean {
      val pending =
        when (state) {
          UpdateState.Idle, UpdateState.Checking -> null
          is UpdateState.Available -> state.release
          is UpdateState.Downloading -> state.release
          is UpdateState.Ready -> state.release
          is UpdateState.Installing -> state.release
        }
      return pending != null && pending.versionCode == dismissed
    }
  }
}
