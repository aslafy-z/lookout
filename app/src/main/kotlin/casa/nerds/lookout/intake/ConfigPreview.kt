package casa.nerds.lookout.intake

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ConfigException
import casa.nerds.lookout.kube.Kubeconfig
import casa.nerds.lookout.kube.RancherRoute
import casa.nerds.lookout.store.PastedConfig
import casa.nerds.lookout.talos.Talosconfig
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt

/**
 * What a config that came from another app or a QR code would add, for its owner to confirm:
 * nothing of it is stored before. A refusal is what the stores would answer to the same text.
 * None of these prints the text it holds.
 */
sealed interface ConfigPreview {
  /**
   * A kubeconfig; [note] is what is wrong with the file that keeps none of its contexts out.
   * [routes] tells the ways to a cluster of Rancher apart, when the file has both.
   */
  class Kube(val text: String, val contexts: List<Line>, val note: Txt? = null) : ConfigPreview {
    val routes: Txt?
      get() = txt(R.string.import_rancher_routes).takeIf { contexts.any { it.rancher is RancherRoute.ThroughRancher } && contexts.any { it.rancher is RancherRoute.Direct } }
  }

  class Talos(val text: String, val contexts: List<Line>) : ConfigPreview

  /** Nothing to add: [why], the [fix] when there is one, and the parser's own words in [detail]. */
  class Refused(val why: Txt, val fix: Txt? = null, val detail: String? = null) : ConfigPreview

  /**
   * A context by its [name], with [where] it leads (a server, endpoints) or the [problem] that
   * keeps it from working and its [fix]. [rancher] is the way it takes to a cluster of Rancher.
   */
  data class Line(val name: String, val where: String?, val problem: Txt?, val fix: Txt? = null, val rancher: RancherRoute? = null) {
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
      return Kube(text, config.contexts.map { named -> runCatching { config.resolve(named.name) }.fold({ Line(named.name, it.server, null, rancher = it.rancher) },{ problem(named.name, null, it) }) }, config.currentContextProblem)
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

    private fun problem(name: String, where: String?, e: Throwable): Line = (e as? ConfigException)?.let { Line(name, where, it.what, it.fix) } ?: Line(name, where, e.txt())
  }
}
