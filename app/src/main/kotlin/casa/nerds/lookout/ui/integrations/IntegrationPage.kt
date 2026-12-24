package casa.nerds.lookout.ui.integrations

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.integrations.AlertState
import casa.nerds.lookout.navigation.AlertKey
import casa.nerds.lookout.navigation.AlertLinkKey
import casa.nerds.lookout.navigation.AlertsKey
import casa.nerds.lookout.navigation.ArgoAppsKey
import casa.nerds.lookout.navigation.CephKey
import casa.nerds.lookout.navigation.HelmReleaseKey
import casa.nerds.lookout.navigation.HelmReleasesKey
import casa.nerds.lookout.navigation.IntegrationScreen
import casa.nerds.lookout.navigation.SilenceKey
import casa.nerds.lookout.navigation.SilencedAlertsKey
import casa.nerds.lookout.navigation.SilencesKey
import casa.nerds.lookout.navigation.TopLevel
import casa.nerds.lookout.navigation.VeleroFileKey

/** The [screen] of an integration. */
@Composable
fun IntegrationPage(screen: IntegrationScreen, onBack: () -> Unit, navigate: (NavKey) -> Unit, openTab: (TopLevel) -> Unit) {
  when (screen) {
    AlertsKey -> AlertsScreen(onBack, navigate)
    SilencedAlertsKey -> AlertsScreen(onBack, navigate, first = AlertState.SILENCED)
    is AlertLinkKey -> AlertsScreen(onBack, navigate, wanted = screen)
    is AlertKey -> AlertScreen(screen, onBack, navigate)
    SilencesKey -> SilencesScreen(onBack, navigate)
    is SilenceKey -> SilenceScreen(screen, onBack, navigate)
    ArgoAppsKey -> ArgoAppsScreen(onBack, navigate)
    CephKey -> CephScreen(onBack, navigate, openTab)
    HelmReleasesKey -> HelmReleasesScreen(onBack, navigate)
    is HelmReleaseKey -> HelmReleaseScreen(screen, onBack, navigate)
    is VeleroFileKey -> VeleroFileScreen(screen, onBack, navigate)
  }
}
