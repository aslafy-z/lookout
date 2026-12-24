package casa.nerds.lookout.ui.integrations

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.AlertExpr
import casa.nerds.lookout.integrations.AlertLines
import casa.nerds.lookout.integrations.AlertRules
import casa.nerds.lookout.integrations.RuleGroup
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.text.clockOf
import casa.nerds.lookout.ui.components.ChartLevel
import casa.nerds.lookout.ui.components.ChartLine
import casa.nerds.lookout.ui.components.ChartMark
import casa.nerds.lookout.ui.components.ChartUnit
import casa.nerds.lookout.ui.components.LineChart
import casa.nerds.lookout.ui.components.LocalChartReadAt
import casa.nerds.lookout.ui.components.LoneChart
import casa.nerds.lookout.ui.components.MetricRead
import casa.nerds.lookout.ui.components.PANEL_TIMEOUT
import casa.nerds.lookout.ui.components.bytes
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.components.figures
import casa.nerds.lookout.ui.components.nearest
import casa.nerds.lookout.ui.components.rememberMetricsStore
import casa.nerds.lookout.ui.components.rememberRead
import casa.nerds.lookout.ui.components.seconds
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.LookoutTheme
import java.time.Instant

/** What the numbers of a rule count, as the names in its expression tell. */
internal enum class Measure(val unit: ChartUnit, val say: (Double) -> String) {
  NUMBER(ChartUnit.NUMBER, ::figures),
  BYTES(ChartUnit.BYTES, ::bytes),
  SECONDS(ChartUnit.SECONDS, ::seconds);

  companion object {
    private val STRING = Regex(""""(?:[^"\\]|\\.)*"""")

    /** What turns a size or a time into another thing: a share, a pace, a count. */
    private val TURNED = Regex("""/|\b(rate|irate|increase|delta|idelta|deriv|predict_linear|changes|resets|count)\b""")
    private val LATENCY = Regex("""\bhistogram_quantile\b.*_seconds_bucket\b""", RegexOption.DOT_MATCHES_ALL)

    /** The seconds of `x_timestamp_seconds` count from 1970: they say a length once taken from `time()`. */
    private val LENGTH = Regex("""\btime\s*\(|(?<!_timestamp)_seconds\b""")

    /** What [expr] measures; a plain number when nothing tells. */
    fun of(expr: String): Measure {
      val names = STRING.replace(expr, "")
      return when {
        LATENCY.containsMatchIn(names) -> SECONDS
        TURNED.containsMatchIn(names) -> NUMBER
        "_bytes" in names -> BYTES
        LENGTH.containsMatchIn(names) -> SECONDS
        else -> NUMBER
      }
    }
  }
}

/** How often the rule of an alert is asked again while its page shows. */
private const val RULE_POLL = 5 * 60_000L

/**
 * What the rule of [alert] compares, from the address of the alert, else from what evaluates the
 * rules. Null when nothing can be drawn of it: no metrics store, an alert of another cluster, a
 * rule that compares nothing.
 */
@Composable
fun rememberAlertExpr(alert: AmAlert): AlertExpr? {
  if (alert.elsewhere != null || rememberMetricsStore() == null) return null
  val given = remember(alert.generatorURL) { AlertExpr.inAddress(alert.generatorURL) }
  val rules = if (given == null) rememberRules(alert.name) else null
  val told = given ?: remember(rules, alert) { rules?.let { AlertRules.expression(it, alert) } }
  return remember(told) { told?.let(AlertExpr::of) }
}

/** [alert] with the text of its rule when it is over: the store that remembers it has its labels alone. */
@Composable
fun rememberWorded(alert: AmAlert): AmAlert {
  if (alert.ended == null) return alert
  val rules = rememberRules(alert.name)
  return remember(rules, alert) { if (rules == null) alert else alert.copy(annotations = AlertRules.annotations(rules, alert)) }
}

/** The rules called [name] as the engines of the cluster tell them, null until one does. */
@Composable
private fun rememberRules(name: String): List<RuleGroup>? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return null
  val read =
    rememberRead("alert-rule|$name", RULE_POLL) {
      val client = kube()
      app.integrations.of(cluster.key, client).ruleEngines().flatMap { engine ->
        try {
          AlertRules.groups(client, engine, name)
        } catch (_: KubeApiException) {
          // Another engine may hold the rule.
          emptyList()
        }
      }
    } ?: return null
  val loaded by read.collectOnPage()
  return loaded.value
}

/** What the rule of [alert] measured of [expr], from before it [started] until now or a while after its end, against what makes it fire. */
@Composable
fun AlertChart(alert: AmAlert, expr: AlertExpr, started: Instant) {
  val window = remember(started) { AlertLines.window(started, Instant.now(), alert.ended?.at) }
  val measure = remember(expr) { Measure.of(expr.measured) }
  val title = stringResource(R.string.alert_chart)
  LoneChart(window) {
    MetricRead(
      "alert|${alert.fingerprint}|${window.key}|$expr",
      title,
      fetch = { AlertLines.read(it, expr, alert.labels, started, window, PANEL_TIMEOUT) },
      value = { lines, _ -> lines.measured.lastOrNull()?.let { measure.say(it.value) } ?: "–" },
      valueAt = { lines, at -> lines.measured.nearest(at, window.reach())?.let { measure.say(it.value) } },
    ) { lines ->
      val level = expr.level
      val values = lines.measured.map { it.value }
      val low = expr.op.startsWith("<")
      // What a rule measures may have gaps while all is well: a latency without a request, a metric scraped every 15 min.
      CompositionLocalProvider(LocalChartReadAt provides null) {
        LineChart(
          title,
          if (level != null) listOf(ChartLine(lines.measured, LookoutTheme.colors.usage))
          else listOf(
            ChartLine(lines.measured, LookoutTheme.colors.usage, stringResource(R.string.alert_chart_measured)),
            ChartLine(lines.bar, LookoutTheme.colors.usageSoft, stringResource(R.string.alert_chart_fires, expr.op)),
          ),
          window,
          measure.say,
          measure.unit,
          levels = listOfNotNull(level?.let { ChartLevel(stringResource(R.string.alert_chart_fires, "${expr.op} ${measure.say(it)}"), it, dashed = false) }),
          // What a rule on too little fell to says more than its peak.
          summary = if (low && values.isNotEmpty()) stringResource(R.string.metrics_min, measure.say(values.min()), window.label) else null,
          mark = ChartMark(started, stringResource(R.string.alert_chart_started, clockOf(started, Instant.now()).text())),
        )
      }
    }
  }
}
