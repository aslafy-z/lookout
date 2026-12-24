package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Conditions.condition
import casa.nerds.lookout.integrations.Conditions.namespace
import casa.nerds.lookout.integrations.Conditions.time
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.durationSaid
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.stat
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The pages of what Flux fetches: a GitRepository, an OCIRepository, a Bucket, a HelmRepository, and the HelmChart it makes of one of them. */
object FluxSources {
  const val GIT = "GitRepository"
  const val OCI = "OCIRepository"
  const val BUCKET = "Bucket"
  const val HELM_REPOSITORY = "HelmRepository"
  const val HELM_CHART = "HelmChart"

  /** What Flux deploys, as [kind] and object: a Kustomization or a HelmRelease. */
  data class User(val kind: String, val obj: JsonObject)

  /**
   * The page of [obj], a source of [kind]: where it is, what it follows there, the revision it
   * holds and since when, then those of [users] that are made from it. That there is none is only
   * said when [users] are [complete].
   */
  fun page(kind: String, obj: JsonObject, users: List<User>, complete: Boolean, now: Instant): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val url = spec?.at("url")?.text()
    val artifact = obj.at("status", "artifact")
    val revision = artifact?.at("revision")?.text()
    // An OCI HelmRepository is an address: no controller of Flux reads it, and it has no state.
    val state = if (kind == HELM_REPOSITORY && obj.condition("Ready") == null && spec?.at("type")?.text() == "oci") null else FluxPages.fluxState(obj)
    val stale = state?.first == R.string.state_not_ready
    val fetched = time(artifact?.at("lastUpdateTime"))
    val stats =
      listOfNotNull(
        // The digest of an index or of a bucket names nothing a person knows.
        revision?.takeIf { kind != HELM_REPOSITORY && kind != BUCKET }?.let { stat(if (kind == GIT) FluxPages.shortRevision(it).substringAfter('@') else FluxPages.shortRevision(it), R.string.stat_revision, stale) },
        fetched?.let { Stat(ObjectFacts.ago(it, now), txt(R.string.stat_fetched), stale) },
      )
    val source = if (kind == HELM_CHART) FluxPages.fluxReads(obj) else null
    val rows =
      listOfNotNull(
        spec?.at("chart")?.text()?.let { row(R.string.label_chart, it) },
        spec?.at("version")?.text()?.let { row(R.string.label_version, it) },
        source?.let { row(R.string.label_source, "${it.kind}/${it.name}") },
        url?.let { row(R.string.label_address, shown(it)) },
        spec?.at("bucketName")?.text()?.let { row(R.string.label_flux_bucket, it) },
        spec?.at("endpoint")?.text()?.let { row(R.string.label_endpoint, it) },
        followed(kind, spec?.at("ref")),
        revision?.let { row(R.string.label_revision, it) },
        spec?.at("interval")?.text()?.let { row(R.string.label_interval, durationSaid(it)) },
      )
    val urls =
      if (kind != GIT || url == null) emptyMap()
      else listOfNotNull(Argo.web(ArgoSource(repoURL = url))?.let { raw(shown(url)) to it }, revision?.let { r -> Argo.commit(url, r.substringAfterLast(':'))?.let { raw(r) to it } }).toMap()
    val made = users.filter { reads(it.obj, kind, ns, obj.at("metadata", "name")?.text()) }.map { userRow(it, ns) }.sortedWith(compareBy({ it.ok != false }, { it.title }))
    return KindPage(
      stats,
      rows,
      listTitle = if (made.isNotEmpty() || complete) txt(R.string.list_used_by) else null,
      entries = made,
      empty = txt(R.string.intg_flux_source_unused).takeIf { complete },
      headline = state?.let { txt(it.first) },
      problem = state?.second,
      links = listOfNotNull(source?.let { txt(R.string.link_source) to it }, spec?.at("secretRef", "name")?.text()?.let { txt(R.string.link_secret) to Ref("Secret", ns, it) }),
      urls = urls,
      health = FluxPages.health(obj, state?.first, now),
      stopped = FluxPages.stopped(obj),
    )
  }

  /** What of the source is followed, the most precise of [ref] first, as Flux picks it. */
  private fun followed(kind: String, ref: JsonElement?): Pair<Txt, Txt>? {
    fun set(vararg fields: Pair<String, Int>) = fields.firstNotNullOfOrNull { (field, label) -> ref?.at(field)?.text()?.ifEmpty { null }?.let { row(label, it) } }
    return when (kind) {
      GIT -> set("commit" to R.string.label_commit, "name" to R.string.label_git_ref, "semver" to R.string.label_semver, "tag" to R.string.label_tag, "branch" to R.string.label_branch) ?: row(R.string.label_branch, "master")
      OCI -> set("digest" to R.string.label_digest, "semver" to R.string.label_semver, "tag" to R.string.label_tag) ?: row(R.string.label_tag, "latest")
      else -> null
    }
  }

  /** Whether [obj] is made from the source [name] of [kind] in [ns]; a release that describes its chart is made from the HelmChart Flux keeps for it too. */
  private fun reads(obj: JsonObject, kind: String, ns: String?, name: String?): Boolean =
    FluxPages.fluxReads(obj)?.let { it.kind == kind && it.namespace == ns && it.name == name } == true || (kind == HELM_CHART && obj.at("status", "helmChart")?.text() == "$ns/$name")

  private fun userRow(user: User, own: String?): Entry {
    val namespace = user.obj.namespace()
    val name = user.obj.at("metadata", "name")?.text().orEmpty()
    val state = FluxPages.fluxState(user.obj).first
    return Entry(
      name,
      listOfNotNull(raw(user.kind), namespace?.takeIf { it != own }?.let(::raw), txt(state).takeIf { state != R.string.state_ready }).joined(" · "),
      ok = if (state == R.string.state_ready) true else if (state == R.string.state_not_ready) false else null,
      target = Ref(user.kind, namespace, name, FluxPages.fluxGroup(user.kind)),
    )
  }

  /** An address without the password it may hold: `https://user:password@host/path`. */
  private fun shown(url: String): String = url.replace(PASSWORD, "://")

  private val PASSWORD = Regex("""://[^/@]*:[^/@]*@""")
}
