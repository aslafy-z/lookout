package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Conditions.namespace
import casa.nerds.lookout.integrations.Conditions.time
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Stat
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.countStat
import casa.nerds.lookout.kube.durationSaid
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.stat
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The pages of what brings a new image to Git: an ImageRepository lists the tags, an ImagePolicy picks one, an ImageUpdateAutomation commits it. */
object FluxImages {
  const val GROUP = "image.toolkit.fluxcd.io"
  const val REPOSITORY = "ImageRepository"
  const val POLICY = "ImagePolicy"
  const val AUTOMATION = "ImageUpdateAutomation"

  /** The three kinds, with their plurals. */
  internal val KINDS = mapOf(REPOSITORY to "imagerepositories", POLICY to "imagepolicies", AUTOMATION to "imageupdateautomations")

  /** What [obj], of one of the three kinds, gets nothing new without: the ImageRepository of a policy, the Git repository of an automation. */
  internal fun reads(obj: JsonObject): Ref? = repositoryOf(obj) ?: FluxPages.fluxReads(obj)

  private fun repositoryOf(obj: JsonObject): Ref? {
    val ref = obj.at("spec", "imageRepositoryRef")
    return ref.text("name")?.let { Ref(REPOSITORY, ref.text("namespace") ?: obj.namespace(), it, GROUP) }
  }

  /** The page of [obj], of one of the three kinds; null for another [kind]. */
  fun page(kind: String, obj: JsonObject, now: Instant): KindPage? {
    val page =
      when (kind) {
        REPOSITORY -> repository(obj, now)
        POLICY -> policy(obj)
        AUTOMATION -> automation(obj, now)
        else -> return null
      }
    val (headline, problem) = FluxPages.fluxState(obj)
    return page.copy(headline = txt(headline), problem = problem, health = FluxPages.health(obj, headline, now), stopped = FluxPages.stopped(obj))
  }

  private fun repository(obj: JsonObject, now: Instant): KindPage {
    val spec = obj.at("spec")
    val scan = obj.at("status", "lastScanResult")
    val stats =
      listOfNotNull(
        scan.text("tagCount")?.toIntOrNull()?.let { countStat(it, R.plurals.stat_tags) },
        time(scan?.at("scanTime"))?.let { Stat(ObjectFacts.ago(it, now), txt(R.string.stat_scanned), stale(obj)) },
      )
    val rows = listOfNotNull(spec.text("image")?.let { row(R.string.label_image, it) }, spec.text("interval")?.let { row(R.string.label_interval, durationSaid(it)) })
    val tags = scan.list("latestTags").mapNotNull { it.text() }.map { Entry(it) }
    return KindPage(
      stats,
      rows,
      links = listOfNotNull(spec.text("secretRef", "name")?.let { txt(R.string.link_secret) to Ref("Secret", obj.namespace(), it) }),
      lists = listOf(EntryList("flux-tags", txt(R.string.list_latest_tags), tags)).filter { it.entries.isNotEmpty() },
    )
  }

  private fun policy(obj: JsonObject): KindPage {
    val spec = obj.at("spec")
    val latest = image(obj, "latestRef", "latestImage")
    val from = repositoryOf(obj)
    val rows =
      listOfNotNull(
        latest?.let { row(R.string.label_image, untagged(it)) },
        image(obj, "observedPreviousRef", "observedPreviousImage")?.takeIf { it != latest }?.let { row(R.string.label_tag_before, tag(it) ?: it) },
        takes(spec?.at("policy")),
        spec.text("filterTags", "pattern")?.let { row(R.string.label_tag_filter, it) },
      )
    return KindPage(listOfNotNull(latest?.let(::tag)?.let { stat(it, R.string.stat_latest_tag, stale(obj)) }), rows, links = listOfNotNull(from?.let { txt(R.string.link_image_repository) to it }))
  }

  private fun automation(obj: JsonObject, now: Instant): KindPage {
    val spec = obj.at("spec")
    val status = obj.at("status")
    val source = FluxPages.fluxReads(obj)
    val stats =
      listOfNotNull(
        time(status?.at("lastPushTime"))?.let { Stat(ObjectFacts.ago(it, now), txt(R.string.stat_last_push)) },
        time(status?.at("lastAutomationRunTime"))?.let { Stat(ObjectFacts.ago(it, now), txt(R.string.stat_last_run), stale(obj)) },
      )
    val rows =
      listOfNotNull(
        source?.let { row(R.string.label_source, "${it.kind}/${it.name}") },
        spec.text("update", "path")?.let { row(R.string.label_path, it) },
        (spec.text("git", "push", "branch") ?: spec.text("git", "checkout", "ref", "branch"))?.let { row(R.string.label_push_branch, it) },
        status.text("lastPushCommit")?.let { row(R.string.label_last_commit, it) },
        spec.text("interval")?.let { row(R.string.label_interval, durationSaid(it)) },
      )
    // The policies it follows are those of its namespace.
    val images =
      (status?.at("observedPolicies") as? JsonObject).orEmpty().toSortedMap().map { (name, ref) -> Entry(name, shown(ref)?.let(::raw), target = Ref(POLICY, obj.namespace(), name, GROUP)) }
    return KindPage(
      stats,
      rows,
      links = listOfNotNull(source?.let { txt(R.string.link_source) to it }),
      lists = listOf(EntryList("flux-image-policies", txt(R.string.list_image_policies), images)).filter { it.entries.isNotEmpty() },
    )
  }

  /** The rule a policy picks a tag by. Flux sorts them and takes the last: ascending, its default, is the highest. */
  private fun takes(policy: JsonElement?): Pair<Txt, Txt>? {
    policy.text("semver", "range")?.let { return row(R.string.label_semver, it) }
    fun order(field: String, highest: Int, lowest: Int) = policy?.at(field)?.let { row(R.string.label_takes, txt(if (it.text("order") == "desc") lowest else highest)) }
    return order("numerical", R.string.takes_highest_number, R.string.takes_lowest_number) ?: order("alphabetical", R.string.takes_last_name, R.string.takes_first_name)
  }

  /** The image a policy holds in [field] of its status, or in [older], the text v1beta2 also had. */
  private fun image(obj: JsonObject, field: String, older: String): String? = shown(obj.at("status", field)) ?: obj.text("status", older)?.ifEmpty { null }

  /** `name:tag`, as an image is written; its digest, which names nothing a person knows, is left out. */
  private fun shown(ref: JsonElement?): String? = ref.text("name")?.let { name -> ref.text("tag")?.let { "$name:$it" } }

  private fun tag(image: String): String? = image.substringBefore('@').substringAfterLast('/').substringAfter(':', "").ifEmpty { null }

  private fun untagged(image: String): String = image.substringBefore('@').removeSuffix(tag(image)?.let { ":$it" }.orEmpty())

  /** Whether what [obj] holds is of before it failed. */
  private fun stale(obj: JsonObject): Boolean = FluxPages.fluxState(obj).first == R.string.state_not_ready
}
