package casa.nerds.lookout.kube

import casa.nerds.lookout.kube.CreateForm.Field
import casa.nerds.lookout.kube.CreateForm.Problem
import casa.nerds.lookout.kube.CreateForm.Problem.What
import casa.nerds.lookout.kube.SchemaSkeleton.ValueType
import java.time.OffsetDateTime
import java.util.Base64
import java.util.UUID

/**
 * Whether a text typed in the form of a new object is one the API server takes, told before the
 * dry run: what the schema of the kind says of the field (its bounds, its length, its pattern,
 * its format), and the rules built-in kinds keep in code (names, labels, ports, quantities).
 * What only the server knows (a quota, a webhook, a name taken) is left to the dry run.
 */
object FormChecks {

  /** What is wrong with [text] for [field] of a new [type], which the schema describes as [entry]; null for a text to send or left out. */
  fun problem(type: ResourceType, field: Field, text: String, entry: SchemaEntry?): Problem? {
    CreateForm.problem(field, text)?.let { return it }
    val t = text.trim()
    if (t.isEmpty() || field.type == ValueType.YAML || field.type == ValueType.CHOICE || field.type == ValueType.LIST) return null
    return if (field == CreateForm.NAME) name(type, t) else if (field == CreateForm.NAMESPACE) short(t) else known(field, t) ?: entry?.let { described(field, t, it) }
  }

  private fun name(type: ResourceType, t: String): Problem? =
    when {
      type.group == RBAC -> Problem(What.PATTERN, "[^/%]+").takeIf { t == "." || t == ".." || '/' in t || '%' in t }
      (type.kind to type.group) in SHORT -> short(t)
      else -> MOST[type.kind to type.group]?.let { most -> Problem(What.LENGTH, "≤ $most").takeIf { t.length > most } } ?: long(t)
    }

  private fun long(t: String) = Problem(What.LENGTH, "≤ $NAME_MOST").takeIf { t.length > NAME_MOST } ?: Problem(What.NAME).takeIf { !ObjectEdits.DNS.matches(t) }

  private fun short(t: String) = Problem(What.LENGTH, "≤ $LABEL_MOST").takeIf { t.length > LABEL_MOST } ?: Problem(What.SHORT_NAME).takeIf { '.' in t || !ObjectEdits.DNS.matches(t) }

  /** The rules built-in kinds keep in code, by the name of the field. */
  private fun known(field: Field, t: String): Problem? {
    val key = field.keys.last()
    val map = field.path.dropLast(if (field.isKey) 2 else 1).lastOrNull()
    return when {
      field.isKey && map in LABELS + "annotations" -> labelKey(t)
      field.isKey && map in DATA -> Problem(What.LABEL).takeIf { t.length > NAME_MOST || !ObjectEdits.DATA_KEY.matches(t) }
      field.isKey -> null
      map in LABELS -> Problem(What.LENGTH, "≤ $LABEL_MOST").takeIf { t.length > LABEL_MOST } ?: Problem(What.LABEL).takeIf { !ObjectEdits.NAME.matches(t) }
      field.type == ValueType.QUANTITY -> Problem(What.QUANTITY).takeIf { !ObjectEdits.QUANTITY.matches(t) }
      key == "image" -> Problem(What.SPACE).takeIf { t.any(Char::isWhitespace) }
      key in REFERENCES -> long(t)
      key in PORTS && field.type != ValueType.TEXT -> port(t)
      field.type == ValueType.INTEGER && (key in COUNTS || key.endsWith("Seconds")) -> Problem(What.RANGE, "≥ 0").takeIf { t.startsWith('-') }
      else -> null
    }
  }

  private fun port(t: String): Problem? {
    val number = t.toLongOrNull()
    return if (number != null) Problem(What.RANGE, "1..65535").takeIf { number !in 1..65_535 } else Problem(What.SHORT_NAME).takeIf { t.length > PORT_MOST || t.none { it in 'a'..'z' } || '.' in t || !ObjectEdits.DNS.matches(t) }
  }

  private fun labelKey(t: String): Problem? {
    val prefix = t.substringBefore('/', "")
    val name = t.substringAfter('/')
    val right = name.length <= LABEL_MOST && ObjectEdits.NAME.matches(name) && ('/' !in t || (prefix.length <= NAME_MOST && ObjectEdits.DNS.matches(prefix)))
    return Problem(What.LABEL).takeIf { !right }
  }

  /** What the schema itself says of the value. */
  private fun described(field: Field, t: String, entry: SchemaEntry): Problem? {
    val number = if (field.type == ValueType.INTEGER || field.type == ValueType.NUMBER) t.toBigDecimalOrNull() else null
    for (limit in entry.limits) {
      if (limit.kind == SchemaLimit.Kind.RANGE && number != null && !limit.holds(number)) return Problem(What.RANGE, limit.text)
      if (limit.kind == SchemaLimit.Kind.LENGTH && number == null && !limit.holds(t.length.toBigDecimal())) return Problem(What.LENGTH, limit.text)
    }
    if (field.type == ValueType.INTEGER && entry.format == "int32" && t.toIntOrNull() == null) return Problem(What.RANGE, "≤ ${Int.MAX_VALUE}")
    if (field.type != ValueType.TEXT) return null
    // A pattern this platform cannot read, or a text too long to try it on, is left to the server.
    val pattern = entry.pattern?.takeIf { t.length <= PATTERN_MOST }?.let { runCatching { Regex(it) }.getOrNull() }
    if (pattern != null && !pattern.containsMatchIn(t)) return Problem(What.PATTERN, pattern.pattern)
    val format = if (entry.type == "Duration") "duration" else entry.format
    return format?.takeIf { !formatted(it, t) }?.let { Problem(What.FORMAT, it) }
  }

  private fun formatted(format: String, t: String): Boolean =
    when (format) {
      "date-time" -> runCatching { OffsetDateTime.parse(t) }.isSuccess
      "duration" -> DURATION.matches(t)
      "ipv4" -> IPV4.matches(t)
      "uuid" -> runCatching { UUID.fromString(t) }.isSuccess
      "byte" -> runCatching { Base64.getDecoder().decode(t.filterNot(Char::isWhitespace)) }.isSuccess
      else -> true
    }

  private const val RBAC = "rbac.authorization.k8s.io"

  /** The kinds whose name is one label: no dot, 63 characters. */
  private val SHORT = setOf("Namespace" to "", "Service" to "", "StatefulSet" to "apps")

  /** The longest name of a kind whose name goes on elsewhere: a Job in a label of its pods, a CronJob in the names of its Jobs, which add 11 characters. */
  private val MOST = mapOf(("Job" to "batch") to 63, ("CronJob" to "batch") to 52)
  private val LABELS = setOf("labels", "matchLabels", "nodeSelector", "selector")
  private val DATA = setOf("data", "stringData", "binaryData")
  private val REFERENCES = setOf("claimName", "secretName", "serviceAccountName", "storageClassName", "ingressClassName", "priorityClassName")
  private val PORTS = setOf("containerPort", "hostPort", "port", "targetPort", "nodePort")
  private val COUNTS = setOf("replicas", "parallelism", "completions", "backoffLimit", "revisionHistoryLimit", "successfulJobsHistoryLimit", "failedJobsHistoryLimit")
  private val DURATION = Regex("[-+]?(0|(\\d+(\\.\\d*)?|\\.\\d+)(ns|us|µs|ms|s|m|h)((\\d+(\\.\\d*)?|\\.\\d+)(ns|us|µs|ms|s|m|h))*)")
  private val IPV4 = Regex("((25[0-5]|2[0-4]\\d|1?\\d?\\d)(\\.(?!$)|$)){4}")
  private const val NAME_MOST = 253
  private const val LABEL_MOST = 63
  private const val PORT_MOST = 15
  private const val PATTERN_MOST = 1_000
}
