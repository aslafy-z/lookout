package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What the kubelet asks a container, by the spec of its probes. */
object ContainerProbes {
  private val PROBES = listOf("startupProbe" to R.string.label_probe_startup, "readinessProbe" to R.string.label_probe_readiness, "livenessProbe" to R.string.label_probe_liveness)

  /** A command longer than this is cut: the YAML has it whole. */
  private const val COMMAND = 80

  /** A row for each probe of the [container], in the order they count as it starts: "GET :8080/healthz · every 10 s · timeout 1 s · 3 tries". */
  fun rows(container: JsonElement?): List<Pair<Txt, Txt>> =
    PROBES.mapNotNull { (field, label) ->
      val probe = container.at(field) ?: return@mapNotNull null
      val asked = asked(probe) ?: return@mapNotNull null
      val delay = probe.number("initialDelaySeconds", 0)
      val tries = probe.number("failureThreshold", 3)
      row(
        label,
        listOfNotNull(
            raw(asked),
            if (delay > 0) txt(R.string.probe_after, delay) else null,
            txt(R.string.probe_every, probe.number("periodSeconds", 10)),
            txt(R.string.probe_timeout, probe.number("timeoutSeconds", 1)),
            plural(R.plurals.probe_tries, tries, tries),
          )
          .joined(" · "),
      )
    }

  /** What the probe asks, on a line: the YAML has the headers of a request. */
  private fun asked(probe: JsonElement): String? {
    probe.at("httpGet")?.let { get ->
      val host = get.text("host").orEmpty()
      val path = get.text("path").orEmpty().removePrefix("/")
      return (if (get.text("scheme") == "HTTPS") "HTTPS" else "HTTP") + " GET $host:${get.text("port").orEmpty()}/$path"
    }
    probe.at("tcpSocket")?.let { return "TCP ${it.text("host").orEmpty()}:${it.text("port").orEmpty()}" }
    probe.at("grpc")?.let { return listOfNotNull("gRPC :${it.text("port").orEmpty()}", it.text("service")?.ifEmpty { null }).joinToString(" ") }
    val command = probe.list("exec", "command").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(" ").replace(Regex("\\s+"), " ").trim()
    return command.ifEmpty { null }?.let { if (it.length > COMMAND) it.take(COMMAND).trimEnd() + "…" else it }
  }

  private fun JsonElement.number(field: String, default: Int): Int = text(field)?.toIntOrNull() ?: default
}
