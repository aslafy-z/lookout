package casa.nerds.lookout.talos

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.page.KeyValue
import casa.nerds.lookout.page.MASK
import casa.nerds.lookout.page.PageCopy
import casa.nerds.lookout.page.PageModel
import casa.nerds.lookout.page.PageSection
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.txt
import java.time.Instant

/**
 * A resource as a row of a list shows it: [name] what its spec calls it (null when its id is its
 * name), [summary] its print columns without that name, [ok] what a status field says of its
 * health. Each reads the spec as YAML, so rows are built off the main thread.
 */
data class TalosRow(val resource: CosiResource, val name: String?, val summary: String, val ok: Boolean?)

/** The page of one resource of a machine, as the page of a Kubernetes object lays it out. */
object TalosPage {
  /** The row of [resource], of [type]. A type [TalosGate] masks says nothing of its health. */
  fun row(type: TalosType, resource: CosiResource): TalosRow {
    val name = TalosValues.title(type, resource)
    return TalosRow(resource, name, type.summary(resource, name), if (TalosGate.masked(type)) null else ok(resource))
  }

  /**
   * The page of [resource], of [type], read on [machine]: its metadata as facts, its labels, the
   * top-level fields of its spec (what is nested keeps its YAML and folds when long) and its
   * YAML. A resource has no events and no metrics. The spec of a type [TalosGate] masks shows
   * nothing of itself until shown, its YAML neither, and it does not name the resource.
   */
  fun of(type: TalosType, resource: CosiResource, machine: String, now: Instant = Instant.now()): PageModel {
    val masked = TalosGate.masked(type)
    val name = if (masked) null else TalosValues.title(type, resource)
    // Each fact with what its copy takes: the value itself, and a time as the machine wrote it.
    val facts =
      listOfNotNull(
        fact(R.string.talos_meta_type, resource.type.ifEmpty { type.type }),
        fact(R.string.talos_meta_namespace, resource.namespace.ifEmpty { type.defaultNamespace }),
        name?.let { fact(R.string.talos_meta_id, resource.id) },
        fact(R.string.talos_meta_version, resource.version),
        fact(R.string.label_phase, resource.phase),
        fact(R.string.label_owner, resource.owner),
        resource.created?.let { Triple(txt(R.string.label_created), ObjectFacts.ago(it, now) + " · $it", it.toString()) },
        resource.updated?.let { Triple(txt(R.string.talos_meta_updated), ObjectFacts.ago(it, now) + " · $it", it.toString()) },
      )
    // A field that holds an empty string says nothing: it is left out, as an empty detail is.
    val spec = TalosSpecRows.of(resource.yamlSpec).filter { it.nested != null || !it.value.isNullOrEmpty() }.map(::value)
    val sections =
      listOfNotNull(
        PageSection.Facts(txt(R.string.object_details), facts.map { (label, shown, _) -> label to shown }, copies = facts.associate { (label, _, copy) -> label to copy }),
        resource.labels.takeIf { it.isNotEmpty() }?.let { labels -> PageSection.Values(txt(R.string.object_labels), labels.toSortedMap().map { (k, v) -> KeyValue(k, v) }) },
        PageSection.Values(txt(R.string.talos_spec), spec, empty = txt(R.string.talos_spec_no_rows).takeIf { spec.isEmpty() }, masked = txt(R.string.talos_spec_masked).takeIf { masked }),
      )
    val metadata = resource.metadataYaml()
    return PageModel(
      title = name ?: resource.id,
      subtitle = "$machine · ${type.name}",
      copies =
        listOfNotNull(
          PageCopy(txt(R.string.copy_id), resource.id),
          name?.let { PageCopy(txt(R.string.copy_name), it) },
          PageCopy(txt(R.string.copy_type), resource.type.ifEmpty { type.type }),
        ),
      sections = sections,
      yaml = metadata + resource.specYaml(),
      maskedYaml = if (masked) metadata + "spec: $MASK" else null,
      events = null,
    )
  }

  /**
   * What a status field of [resource] says of its health: `ready`, `healthy`, `synced`,
   * `nodeReady` or `status.ready`, the first one that holds a boolean. Null when none does: a
   * field such as a link's state says nothing of health (an unused port is down).
   */
  fun ok(resource: CosiResource): Boolean? {
    val spec = resource.specTree()
    return HEALTH_FIELDS.firstNotNullOfOrNull { path -> spec.valueAt(path)?.toBooleanStrictOrNull() }
  }

  private val HEALTH_FIELDS = listOf(listOf("ready"), listOf("healthy"), listOf("synced"), listOf("nodeReady"), listOf("status", "ready"))

  private fun fact(label: Int, value: String): Triple<Txt, Txt, String>? = value.takeIf { it.isNotEmpty() }?.let { Triple(txt(label), raw(it), it) }

  private fun value(field: SpecRow): KeyValue {
    val nested = field.nested
    if (nested != null) {
      val detail = if (field.list) plural(R.plurals.talos_spec_items, field.size, field.size) else plural(R.plurals.talos_spec_fields, field.size, field.size)
      return KeyValue(field.key, nested, detail = detail, yaml = true)
    }
    val value = field.value.orEmpty()
    return KeyValue(field.key, value, shown = TalosValues.size(field.key, value)?.let { txt(R.string.talos_size_of, it, value) })
  }
}
