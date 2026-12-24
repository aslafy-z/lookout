package casa.nerds.lookout.navigation

import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.integrations.VeleroFile
import casa.nerds.lookout.integrations.VeleroFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.PolymorphicModuleBuilder
import kotlinx.serialization.modules.subclass

/**
 * A screen of an integration. It says itself how the app shows it, so what lays the screens out,
 * docks them and reopens them names none; `IntegrationPage` draws each.
 */
sealed interface IntegrationScreen : NavKey {
  /** Where it goes on a window with room for two panes. */
  val pane: Pane
    get() = Pane.DETAIL

  /** What the strip over it names when it is a log, docked under the panes of a tall window; null when it does not dock. */
  val dock: String?
    get() = null

  /** Whether it reads a Secret as it opens: it then waits for a tap. */
  val readsSecret: Boolean
    get() = false

  /** The screen the app opens again on in its place after an update; null when opening it does more than read. */
  val reopens: NavKey?
    get() = this
}

@Serializable
data object AlertsKey : IntegrationScreen {
  override val pane get() = Pane.LIST
}

/** The alerts of the Alertmanager in use, opened on those a silence holds back. */
@Serializable
data object SilencedAlertsKey : IntegrationScreen {
  override val pane get() = Pane.LIST
}

/** One alert of the Alertmanager in use, named by its fingerprint. */
@Serializable data class AlertKey(val fingerprint: String) : IntegrationScreen

/** The alert a link names: the alert list, which opens that alert once it is read, or says that it is gone, by its [name] and with the way to what it was [about] when the link has them. */
@Serializable
data class AlertLinkKey(val fingerprint: String, val name: String? = null, val about: ObjectKey? = null) : IntegrationScreen {
  override val pane get() = Pane.LIST

  /** The plain list: the alert it opened is a screen of its own on the stack. */
  override val reopens get() = AlertsKey
}

/** The silences of the Alertmanager in use. */
@Serializable
data object SilencesKey : IntegrationScreen {
  override val pane get() = Pane.LIST
}

/** One silence of the Alertmanager in use, named by its id. */
@Serializable data class SilenceKey(val id: String) : IntegrationScreen

@Serializable
data object ArgoAppsKey : IntegrationScreen {
  override val pane get() = Pane.LIST
}

@Serializable data object CephKey : IntegrationScreen

/** The releases installed with Helm. */
@Serializable
data object HelmReleasesKey : IntegrationScreen {
  override val pane get() = Pane.LIST
}

/** One Helm release, by the namespace that stores it and its name. Its page reads the Secret that stores it. */
@Serializable
data class HelmReleaseKey(val namespace: String, val name: String) : IntegrationScreen {
  override val readsSecret get() = true
}

/** A file Velero keeps of a backup or a restore, as last read: a log, what a backup holds, errors and warnings. */
@Serializable
data class VeleroFileKey(val file: VeleroFile) : IntegrationScreen {
  private val log get() = file.target in VeleroFiles.LOGS

  override val pane get() = if (log) Pane.FULL else Pane.DETAIL

  override val dock get() = file.owner.takeIf { log }

  /** Reading the file writes a request to the cluster. */
  override val reopens: NavKey? get() = null
}

/** The screens of the integrations that a view reopens on. */
internal fun PolymorphicModuleBuilder<NavKey>.integrationScreens() {
  subclass(AlertsKey::class)
  subclass(SilencedAlertsKey::class)
  subclass(AlertKey::class)
  subclass(AlertLinkKey::class)
  subclass(SilencesKey::class)
  subclass(SilenceKey::class)
  subclass(ArgoAppsKey::class)
  subclass(HelmReleasesKey::class)
  subclass(CephKey::class)
}
