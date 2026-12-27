package casa.nerds.lookout.navigation

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import casa.nerds.lookout.LinkActivity
import casa.nerds.lookout.R

/**
 * What a long press on the app's icon offers: a search ready to type, and the tabs but Now, which a
 * tap on the icon opens. Each is a link of the app, so the app lock asks first. They name nothing
 * of a cluster: the launcher shows them while the app is locked.
 */
enum class IconShortcut(@StringRes val label: Int, @DrawableRes val icon: Int, val target: LinkTarget) {
  SEARCH(R.string.search_open, R.drawable.ic_shortcut_search, LinkTarget.Search()),
  MACHINES(R.string.tab_orbit, R.drawable.ic_shortcut_machines, LinkTarget.Machines),
  EVENTS(R.string.tab_events, R.drawable.ic_shortcut_events, LinkTarget.Events);

  companion object {
    /** Hands them to the launcher. Written here and not in the manifest, where a shortcut needs the application id, which each channel has its own of. */
    fun publish(context: Context) {
      val shortcuts =
        entries.map {
          ShortcutInfo.Builder(context, it.name.lowercase())
            .setShortLabel(context.getString(it.label))
            .setIcon(Icon.createWithResource(context, it.icon))
            .setIntent(Intent(Intent.ACTION_VIEW, Uri.parse(Links.text(it.target)), context, LinkActivity::class.java))
            .setRank(it.ordinal)
            .build()
        }
      val _ = context.getSystemService(ShortcutManager::class.java)?.setDynamicShortcuts(shortcuts)
    }
  }
}
