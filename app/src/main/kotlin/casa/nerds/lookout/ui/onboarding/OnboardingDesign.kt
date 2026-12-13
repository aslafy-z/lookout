package casa.nerds.lookout.ui.onboarding

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Design study AW1 (first run and the add-cluster wizard), on a design branch only: which flow
 * the first run and the switcher's "Add a cluster" show, picked with the `design_onboarding`
 * extra or in Settings. "0" is main as it is; "A" a welcome then one setup page; "B" a guided
 * wizard, one question a screen; "C" the demo first, the wizard in sheets over the app.
 */
object OnboardingDesign {
  val options = listOf("0", "A", "B", "C")

  val option = MutableStateFlow("A")

  /** The add-cluster wizard, opened from the switcher's "Add a cluster". */
  val wizard = MutableStateFlow(false)

  /** How many first-run screens or wizards cover the app now, status bar included. */
  val covering = MutableStateFlow(0)

  /** True while a wizard waits for a kubeconfig: it takes the one picked, pasted, scanned or shared, in place of the import sheet. */
  val taking = MutableStateFlow(false)
}
