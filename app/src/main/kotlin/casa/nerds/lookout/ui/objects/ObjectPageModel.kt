package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.DesignedObject
import casa.nerds.lookout.kube.AdmissionPages
import casa.nerds.lookout.navigation.Links
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.page.KeyValue
import casa.nerds.lookout.page.PageCopy
import casa.nerds.lookout.page.PageProblem
import casa.nerds.lookout.page.PageModel
import casa.nerds.lookout.page.PageSection
import casa.nerds.lookout.text.txt

/** What the header of [key]'s page says under its name: its kind and namespace. */
fun ObjectKey.subtitle(): String = listOfNotNull(kind, namespace).joinToString(" · ")

/** What the header of [key]'s page copies: its name, and its `lookout://` link in [cluster]. */
fun ObjectKey.copies(cluster: String?): List<PageCopy> = listOf(PageCopy(txt(R.string.copy_name), name), PageCopy(txt(R.string.copy_link), Links.text(this, cluster)))

/**
 * The page of a Kubernetes object, from what [ObjectViewModel] read of it in [cluster]: the
 * keys and values of its kind (a ConfigMap's, a Secret's, each hidden until shown), its details,
 * its conditions, its labels and annotations, its events and its YAML. What only its kind has
 * (tiles, containers, pods, endpoints, a rollout, the designed Overview of an integration's
 * object) is drawn above these by the screen.
 */
fun ObjectDetail.model(cluster: String?, admissionRow: Boolean = false): PageModel {
  val kind = page
  // The design study of #212: the admission checks as one row of Details that opens their sheet.
  val admissionFact = admission?.takeIf { admissionRow }?.let { txt(R.string.adm_section) to AdmissionPages.detailsValue(it) }
  // A long failure in the cluster's words is a notice under the headline, in place of the line.
  val said = PageProblem.notice(problem, health)
  return PageModel(
    title = key.name,
    subtitle = key.subtitle(),
    copies = key.copies(cluster),
    headline = headline,
    problem = problem.takeIf { said == null },
    health = health,
    failure = said,
    sections =
      listOfNotNull(
        kind?.values?.takeIf { it.isNotEmpty() }?.let { PageSection.Values(kind.listTitle ?: txt(R.string.list_keys), it) },
        PageSection.Facts(txt(R.string.object_details), facts + listOfNotNull(admissionFact), urls, opens = setOfNotNull(admissionFact?.first), failing = setOfNotNull(admissionFact?.first?.takeIf { admission?.blocking?.isNotEmpty() == true })),
        // An Argo CD app's conditions have no status: its designed Overview shows each with its message in full.
        PageSection.Conditions(txt(R.string.object_conditions), if (designed is DesignedObject.Application) emptyList() else conditions),
        PageSection.Values(txt(R.string.object_labels), labels.map { (k, v) -> KeyValue(k, v) }),
        PageSection.Values(txt(R.string.object_annotations), annotations.map { (k, v) -> KeyValue(k, v) }),
      ),
    yaml = yaml,
    maskedYaml = maskedYaml,
    events = events,
    eventsFailure = eventsFailure,
  )
}
