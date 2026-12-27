package casa.nerds.lookout.ui.integrations

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.ServiceRef
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.Severity
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.page.PageProblem
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.ui.objects.Link
import casa.nerds.lookout.ui.objects.LinkChip

/** What keeps alerts from firing or from being sent, over their list: an empty one says nothing then. The Services of what is at fault open from it. */
@Composable
internal fun AlertRulesCard(item: AttentionItem.AlertRules, navigate: (NavKey) -> Unit, modifier: Modifier = Modifier) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val found by app.integrations.found.collectAsStateWithLifecycle()
  val services = remember(found, item.engine) { item.services(found.orEmpty()) }
  Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    item.card()?.let { NoticeView(it) }
    services.forEach { service ->
      val target = ObjectKey("Service", service.namespace, service.name)
      LinkChip(Link(txt(R.string.link_svc), service.name, target)) { navigate(target) }
    }
  }
}

/** The item as the card of a page: what Now says of it, then the error, under Details when it is long. */
internal fun AttentionItem.AlertRules.card(): Notice? {
  val wrote = error?.trim()?.ifEmpty { null }?.let(::raw)
  val long = wrote?.takeIf(PageProblem::long)
  return PageProblem.card(title, if (long == null) joined("\n", said, wrote) else said, if (severity == Severity.FAIL) PageHealth.FAIL else PageHealth.WARN, found = said.takeIf { long != null }, said = long)
}

/** The Services of the engines the item names, among the integrations [found]. */
internal fun AttentionItem.AlertRules.services(found: List<Integration>): List<ServiceRef> {
  val engines = engine.split(", ")
  return found.filter { it.kind.title in engines }.mapNotNull { it.service }.distinctBy { it.namespace to it.name }
}
