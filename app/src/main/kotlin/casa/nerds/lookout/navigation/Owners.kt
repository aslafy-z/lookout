package casa.nerds.lookout.navigation

import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt

/**
 * What becomes of a change made here to an object its owner keeps as its own source has it:
 * [line] on the banner of the object's page, [title] and [body] in the sheet of the change.
 */
data class LiveEdit(val line: Txt, val title: Txt, val body: Txt) {
  companion object {
    /** Of an object kept by [owner], whose way with a change is not known. */
    fun unknown(owner: Txt): LiveEdit = LiveEdit(txt(R.string.object_gitops_owner_unknown, owner), txt(R.string.managed_may, owner), txt(R.string.managed_in_git))
  }
}

/**
 * What applied an object and keeps it, by [name], as the integration [by] tells it. [label] is
 * what it is called. [target] is the page that opens it, null when this
 * cluster has no screen for it (its integration is off, or its marks do not say its namespace).
 * [edit] is null for an owner that puts nothing back. [made] says that it created the object.
 */
data class Owner(val by: IntegrationKind, val name: String, val label: Txt, val target: NavKey?, val edit: LiveEdit? = null, val made: Boolean = false) {
  /** The banner of an object it owns. */
  val line: Txt
    get() = edit?.line ?: txt(R.string.object_gitops_owner_unknown, label)
}
