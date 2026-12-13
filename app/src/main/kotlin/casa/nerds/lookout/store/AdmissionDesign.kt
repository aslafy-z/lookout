package casa.nerds.lookout.store

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Where an object's page shows the admission checks its writes go through, for the design study
 * of #212 (round 2). Temporary: the switch goes once the owner picks a placement.
 */
enum class AdmissionPlacement(val stored: String) {
  /** In the Overview: the checks that are down or not known, then one row that opens the full list in a sheet. */
  SECTION("section"),

  /** On a tab of their own, "Admission N". */
  TAB("tab"),

  /** One row in Details that opens the full list in a sheet. */
  DETAILS("details"),

  /** The checks that are down or not known in the Overview, else nothing there; one row in Details opens the full list. */
  MIX("mix");

  companion object {
    fun of(stored: String?): AdmissionPlacement = entries.firstOrNull { it.stored == stored } ?: SECTION
  }
}

/**
 * The design-study switch of #212: the [placement] of an object's admission checks and, for the
 * demo cluster, whether the webhook its policy engine calls is down ([demoDown]). Kept on the
 * device; set in Settings or, on a debug build, in the shared preferences `design_admission`.
 */
object AdmissionDesign {
  private var prefs: SharedPreferences? = null
  private val _placement = MutableStateFlow(AdmissionPlacement.SECTION)
  val placement: StateFlow<AdmissionPlacement> = _placement.asStateFlow()
  private val _demoDown = MutableStateFlow(true)
  val demoDown: StateFlow<Boolean> = _demoDown.asStateFlow()

  fun init(context: Context) {
    val p = context.getSharedPreferences("design_admission", Context.MODE_PRIVATE)
    prefs = p
    _placement.value = AdmissionPlacement.of(p.getString(KEY_PLACEMENT, null))
    _demoDown.value = p.getBoolean(KEY_DEMO_DOWN, true)
  }

  fun set(placement: AdmissionPlacement) {
    prefs?.edit()?.putString(KEY_PLACEMENT, placement.stored)?.apply()
    _placement.value = placement
  }

  fun setDemoDown(down: Boolean) {
    prefs?.edit()?.putBoolean(KEY_DEMO_DOWN, down)?.apply()
    _demoDown.value = down
  }

  private const val KEY_PLACEMENT = "placement"
  private const val KEY_DEMO_DOWN = "demo_down"
}
