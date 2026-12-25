package casa.nerds.lookout.intake

import casa.nerds.lookout.R
import casa.nerds.lookout.cloud.aws.AwsConfig
import casa.nerds.lookout.cloud.aws.AwsWay
import casa.nerds.lookout.kube.ConfigException
import casa.nerds.lookout.kube.KubeWay
import casa.nerds.lookout.kube.Kubeconfig
import casa.nerds.lookout.kube.RancherRoute
import casa.nerds.lookout.store.KubeImport
import casa.nerds.lookout.store.PastedConfig
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.talos.Talosconfig
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt

/**
 * What a config that came from another app or a QR code would add, for its owner to confirm:
 * nothing of it is stored before. A refusal is what the stores would answer to the same text.
 * None of these prints the text it holds.
 */
sealed interface ConfigPreview {
  /**
   * A kubeconfig; [note] is what is wrong with the file that keeps none of its contexts out.
   * [routes] tells the ways to a cluster of Rancher apart, when the file has both. [servers] is
   * the server each context names, one that cannot be opened too.
   */
  class Kube(val text: String, val contexts: List<Line>, val note: Txt? = null, val servers: Map<String, String?> = emptyMap()) : ConfigPreview {
    /** Where the contexts go among those [stored]; [only] some of them when given. */
    fun plan(stored: List<StoredCluster>, only: Set<String> = servers.keys): KubeImport = KubeImport.plan(stored, servers.filterKeys { it in only }, contexts.associate { it.name to it.way })

    val routes: Txt?
      get() = txt(R.string.import_rancher_routes).takeIf { contexts.any { it.rancher is RancherRoute.ThroughRancher } && contexts.any { it.rancher is RancherRoute.Direct } }

    /**
     * What this file would change in how each context already in [stored] is reached, by the
     * context's name: its name and address are the same, so nothing else tells the two apart.
     */
    fun changes(stored: List<StoredCluster>): Map<String, List<Txt>> =
      contexts
        .associate { line ->
          val same = stored.filter { !it.demo && it.context == line.name && KubeImport.same(it, servers[line.name], line.way) }.mapNotNull { it.way }
          line.name to (line.way?.let { way -> same.flatMap(way::changes).distinct() }.orEmpty())
        }
        .filterValues { it.isNotEmpty() }
  }

  class Talos(val text: String, val contexts: List<Line>) : ConfigPreview

  /**
   * The AWS CLI's config or credentials file, or both: [config] as read, a line per profile with
   * the way it signs in or why a phone cannot, and [note] on the lines that were skipped.
   */
  class Aws(val config: AwsConfig, val contexts: List<Line>, val note: Txt? = null) : ConfigPreview {
    /** How many profiles hold an access key, which the import keeps. */
    val keys: Int
      get() = config.withKeys.size
  }

  /** Nothing to add: [why], the [fix] when there is one, and the parser's own words in [detail]. */
  class Refused(val why: Txt, val fix: Txt? = null, val detail: String? = null) : ConfigPreview

  /**
   * A context by its [name], with [where] it leads (a server, endpoints) or the [problem] that
   * keeps it from working and its [fix]. [rancher] is the way it takes to a cluster of Rancher,
   * [way] how a kubeconfig has the server reached.
   */
  data class Line(val name: String, val where: String?, val problem: Txt?, val fix: Txt? = null, val rancher: RancherRoute? = null, val about: Txt? = null, val way: KubeWay? = null) {
    /** That way, in plain words. */
    val route: Txt?
      get() = rancher?.words
  }

  companion object {
    fun of(text: String): ConfigPreview =
      try {
        when (PastedConfig.of(text)) {
          PastedConfig.KUBECONFIG -> kubeconfig(text)
          PastedConfig.TALOSCONFIG -> talosconfig(text)
          PastedConfig.AWS -> aws(text)
          PastedConfig.UNKNOWN -> Refused(txt(R.string.import_unknown))
        }
      } catch (e: ConfigException) {
        Refused(e.what, e.fix, e.detail)
      } catch (e: Exception) {
        Refused(e.txt())
      }

    private fun kubeconfig(text: String): ConfigPreview {
      val config = Kubeconfig.parse(text)
      if (config.contexts.isEmpty()) return Refused(txt(R.string.kubeconfig_no_context), txt(R.string.kubeconfig_fix_export))
      return Kube(text, config.contexts.map { named -> runCatching { config.resolve(named.name) }.fold({ Line(named.name, it.server, null, rancher = it.rancher, way = KubeWay.of(it)) },{ problem(named.name, null, it) }) }, config.currentContextProblem, config.servers)
    }

    private fun talosconfig(text: String): ConfigPreview {
      val config = Talosconfig.parse(text)
      val current = config.context ?: config.contexts.keys.firstOrNull() ?: return Refused(txt(R.string.talosconfig_no_context))
      // The context in use is the one an import pairs: it has to work.
      config.resolve(current)
      return Talos(
        text,
        config.contexts.map { (name, context) ->
          val where = context.endpoints.joinToString().ifEmpty { null }
          runCatching { config.resolve(name) }.exceptionOrNull()?.let { problem(name, where, it) } ?: Line(name, where, null)
        },
      )
    }

    private fun aws(text: String): ConfigPreview {
      val (config, skipped) = AwsConfig.parse(text)
      if (config.names.isEmpty()) return Refused(txt(R.string.aws_no_profile), txt(R.string.aws_no_profile_fix))
      val note = skipped.takeIf { it.isNotEmpty() }?.let { plural(R.plurals.aws_skipped_lines, it.size, it.joinToString(", ")) }
      return Aws(config, config.names.sorted().map { name -> line(name, config.way(name)!!) }, note)
    }

    /** A profile's line: the way it signs in, or why a phone cannot. */
    private fun line(name: String, way: AwsWay): Line =
      when (way) {
        is AwsWay.Sso -> Line(name, way.startUrl, null, about = way.roleArn?.let { txt(R.string.cloud_method_aws_sso_role, way.roleName, way.accountId, it) } ?: txt(R.string.cloud_method_aws_sso, way.roleName, way.accountId))
        is AwsWay.Keys -> Line(name, null, null, about = way.roleArn?.let { txt(R.string.cloud_method_aws_keys_role, it) } ?: txt(R.string.cloud_method_aws_keys))
        is AwsWay.MissingKeys -> Line(name, null, null, about = way.roleArn?.let { txt(R.string.aws_way_missing_keys_role, way.keysProfile, it) } ?: txt(R.string.aws_way_missing_keys, way.keysProfile))
        is AwsWay.Unusable -> Line(name, null, way.why)
      }

    private fun problem(name: String, where: String?, e: Throwable): Line = (e as? ConfigException)?.let { Line(name, where, it.what, it.fix) } ?: Line(name, where, e.txt())
  }
}
