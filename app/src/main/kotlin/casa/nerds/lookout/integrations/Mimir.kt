package casa.nerds.lookout.integrations

/** What reaching a Grafana Mimir takes beyond the Prometheus API it answers. */
object Mimir {
  /** Where Mimir serves the Prometheus API, queries and the ruler's rules alike. */
  const val PATH_PREFIX = "/prometheus"

  /** The header that names the tenant; Mimir refuses a request without it when multitenancy is on. */
  const val TENANT_HEADER = "X-Scope-OrgID"

  /** The tenant Mimir itself uses when multitenancy is off. */
  const val DEFAULT_TENANT = "anonymous"

  private const val MAX_TENANT = 150

  /** The characters of a tenant ID, and `|` between the tenants of a federated query. */
  private val TENANT = Regex("[A-Za-z0-9!_.*'()|-]+")

  /** [typed] as a tenant to send, the default for nothing typed, or null when Mimir would refuse it. */
  fun tenant(typed: String): String? {
    val t = typed.trim().ifEmpty { DEFAULT_TENANT }
    val ids = t.split('|')
    return t.takeIf { TENANT.matches(it) && ids.none { id -> id.isEmpty() || id == "." || id == ".." || id.length > MAX_TENANT } }
  }

  /** [integration] with [tenant] on every request when it is a Mimir, unchanged otherwise. */
  fun withTenant(integration: Integration, tenant: String): Integration =
    if (integration.kind == IntegrationKind.MIMIR) integration.copy(headers = mapOf(TENANT_HEADER to tenant)) else integration
}

/** What reaching a Grafana Loki takes when it keeps its logs per tenant, as its chart sets it up. */
object Loki {
  /** No tenant named: right for a Loki without multitenancy, or whose gateway names one itself. */
  const val NO_TENANT = ""

  /** [typed] as a tenant to send, [NO_TENANT] for nothing typed, or null when Loki, which takes the IDs Mimir does, would refuse it. */
  fun tenant(typed: String): String? = if (typed.isBlank()) NO_TENANT else Mimir.tenant(typed)

  /** [integration] with [tenant] on every request when it is a Loki and there is one, unchanged when it is another. */
  fun withTenant(integration: Integration, tenant: String): Integration =
    if (integration.kind != IntegrationKind.LOKI) integration
    else integration.copy(headers = if (tenant == NO_TENANT) emptyMap() else mapOf(Mimir.TENANT_HEADER to tenant))
}

/** Which of the found integrations answers the Prometheus API for the app. */
object MetricsStores {
  /** The stores charts read, the first found and on being the one asked. */
  val STORES = listOf(IntegrationKind.VICTORIA_METRICS, IntegrationKind.MIMIR, IntegrationKind.PROMETHEUS)

  /** What answers `/api/v1/rules`: vmalert, the ruler behind a Mimir, or Prometheus itself. */
  val RULE_ENGINES = listOf(IntegrationKind.VMALERT, IntegrationKind.MIMIR, IntegrationKind.PROMETHEUS)

  /**
   * All of [found] that evaluates alerting rules, by the order of [RULE_ENGINES]: those not in
   * [disabled], and a Prometheus that starts off next to a store ([offAtFirst]). Its switch says
   * where charts are read; with a `remoteWrite` it is still the one that evaluates the rules.
   */
  fun ruleEngines(found: List<Integration>, disabled: Set<String>): List<Integration> {
    val asked = found.filter { it.service != null && it.id !in disabled } + offAtFirst(found).filter { it.service != null && it.id in disabled }
    return RULE_ENGINES.flatMap { k -> asked.filter { it.kind == k } }
  }

  /** The store charts read: one a person named comes before all that was found. */
  fun store(found: List<Integration>, disabled: Set<String>): Integration? = pick(found.filter { it.given != null }, disabled) ?: pick(found, disabled)

  /** The first of [found] that is not in [disabled], by the order of [kinds]. */
  fun pick(found: List<Integration>, disabled: Set<String>, kinds: List<IntegrationKind> = STORES): Integration? =
    kinds.firstNotNullOfOrNull { k -> found.firstOrNull { it.kind == k && it.id !in disabled } }

  /**
   * The integrations that start off when a cluster is first looked at: a Prometheus next to
   * VictoriaMetrics or Mimir, which hold what it scraped and answer the same API. One a person
   * named neither starts off nor turns another off.
   */
  fun offAtFirst(found: List<Integration>): List<Integration> {
    val own = found.filter { it.given == null }
    return if (own.any { it.kind == IntegrationKind.VICTORIA_METRICS || it.kind == IntegrationKind.MIMIR }) own.filter { it.kind == IntegrationKind.PROMETHEUS } else emptyList()
  }
}
