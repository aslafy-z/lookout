package casa.nerds.lookout.update

import android.content.pm.PackageInstaller
import android.os.UserManager
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Cause
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.Recovery
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.settings.About

/**
 * What the phone says about installs by Lookout, read when an install is about to start or has
 * failed: the first user restriction of [InstallBlock.RESTRICTIONS] that is set, whether Lookout
 * may ask to install apps (the "Install unknown apps" switch), and whether Samsung made the phone.
 */
data class InstallGate(val restriction: String?, val canRequestInstalls: Boolean, val samsung: Boolean)

/**
 * Why Android does not install Lookout's update, as far as an app can tell. Samsung's Auto
 * Blocker has no public API: it may show as a user restriction, as a blocked or aborted session,
 * or as a plain failure, so a Samsung phone always hears where Auto Blocker is.
 */
enum class InstallBlock {
  /** A user restriction refuses installs by apps that are not a store (or by any app): a device admin, or the phone's own protection. */
  RESTRICTED,

  /** The "Install unknown apps" switch stayed off for Lookout after the person was sent to it. */
  NOT_ALLOWED,

  /** Android answered STATUS_FAILURE_BLOCKED and no setting the app can read explains it. */
  REFUSED,

  /**
   * The install ended before it ran on a Samsung phone (aborted, or a failure with no kind), the
   * way Auto Blocker may stop it. The person's cancel looks the same, so it is told in Settings
   * only, never on the toast.
   */
  STOPPED;

  companion object {
    /** The restrictions that refuse an install by an app that is not a store, as Android's package installer checks them. */
    val RESTRICTIONS = listOf(UserManager.DISALLOW_INSTALL_APPS, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY)

    /**
     * What keeps an install from starting. The switch being off is a block only once the person
     * was [asked] (sent to the switch and back): before, that page is the normal first step.
     */
    fun before(gate: InstallGate, asked: Boolean): InstallBlock? =
      when {
        gate.restriction != null -> RESTRICTED
        asked && !gate.canRequestInstalls -> NOT_ALLOWED
        else -> null
      }

    /**
     * What the session [status] Android answered means, read with the [gate] just after it. An
     * abort with nothing in the gate is the person's cancel, except on a Samsung phone.
     */
    fun after(status: Int, gate: InstallGate): InstallBlock? {
      val found = before(gate, asked = true)
      return when (status) {
        PackageInstaller.STATUS_FAILURE_BLOCKED -> found ?: REFUSED
        PackageInstaller.STATUS_FAILURE_ABORTED -> found ?: STOPPED.takeIf { gate.samsung }
        PackageInstaller.STATUS_FAILURE -> STOPPED.takeIf { found == null && gate.samsung }
        else -> null
      }
    }

    /** The GitHub page of the release [tag], or of every release when it is not known. */
    fun releasePage(tag: String?): String = if (tag == null) "${About.REPOSITORY}/releases" else "${About.REPOSITORY}/releases/tag/$tag"
  }
}

/** A [block] met on a phone made by Samsung or not, with what Android [said] when it said something. */
data class BlockedInstall(val block: InstallBlock, val samsung: Boolean, val said: String?) {
  /** Whether the toast says it: a [InstallBlock.STOPPED] may be the person's own cancel. */
  val onToast: Boolean
    get() = block != InstallBlock.STOPPED

  /** The words above the update's buttons in Settings, with the settings that may lift the block and the release page. */
  fun notice(): Notice {
    val (title, cause) =
      when (block) {
        InstallBlock.RESTRICTED -> R.string.update_blocked_restricted_title to R.string.update_blocked_restricted
        InstallBlock.NOT_ALLOWED -> R.string.update_blocked_not_allowed_title to R.string.update_blocked_not_allowed
        InstallBlock.REFUSED -> R.string.update_blocked_refused_title to R.string.update_blocked_refused
        InstallBlock.STOPPED -> R.string.update_blocked_stopped_title to R.string.update_blocked_stopped
      }
    val admin = R.string.update_blocked_admin.takeIf { block == InstallBlock.RESTRICTED }
    val samsungWay =
      when {
        !samsung -> null
        block == InstallBlock.NOT_ALLOWED -> R.string.update_blocked_samsung_switch
        else -> R.string.update_blocked_samsung
      }
    val body = joined(" ", txt(cause), admin?.let(::txt), samsungWay?.let(::txt), txt(R.string.update_blocked_other_ways))
    val fixes =
      listOfNotNull(
        Fix.ALLOW_INSTALLS.takeIf { block == InstallBlock.NOT_ALLOWED },
        Fix.SECURITY_SETTINGS.takeIf { samsung },
        Fix.RELEASE_PAGE,
      )
    return Notice(
      Cause.DENIED,
      txt(title),
      body,
      said?.takeIf { it.isNotBlank() }?.let(::raw),
      tone = if (block == InstallBlock.STOPPED || block == InstallBlock.NOT_ALLOWED) Tone.CAUTION else Tone.CRITICAL,
      recovery = Recovery.PERSON,
      scope = Scope.SECTION,
      fixes = fixes,
    )
  }
}
