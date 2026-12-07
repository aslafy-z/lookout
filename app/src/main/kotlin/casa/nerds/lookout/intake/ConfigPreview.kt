package casa.nerds.lookout.intake

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Kubeconfig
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
  class Kube(val text: String, val contexts: List<Line>) : ConfigPreview

  class Talos(val text: String, val contexts: List<Line>) : ConfigPreview

  class Refused(val why: Txt) : ConfigPreview

  /** A context by its [name], with [where] it leads (a server, endpoints) or the [problem] that keeps it from working. */
  data class Line(val name: String, val where: String?, val problem: Txt?)

  companion object {
    fun of(text: String): ConfigPreview =
      try {
        when (PastedConfig.of(text)) {
          PastedConfig.KUBECONFIG -> kubeconfig(text)
          PastedConfig.TALOSCONFIG -> talosconfig(text)
          PastedConfig.UNKNOWN -> Refused(txt(R.string.import_unknown))
        }
      } catch (e: Exception) {
        Refused(e.txt())
      }

    private fun kubeconfig(text: String): ConfigPreview {
      val config = Kubeconfig.parse(text)
      if (config.contexts.isEmpty()) return Refused(txt(R.string.kubeconfig_no_context))
      return Kube(text, config.contexts.map { named -> runCatching { config.resolve(named.name) }.fold({ Line(named.name, it.server, null) }, { Line(named.name, null, it.txt()) }) })
    }

    private fun talosconfig(text: String): ConfigPreview {
      val config = Talosconfig.parse(text)
      val current = config.context ?: config.contexts.keys.firstOrNull() ?: return Refused(txt(R.string.talosconfig_no_context))
      // The context in use is the one an import pairs: it has to work.
      config.resolve(current)
      return Talos(text, config.contexts.map { (name, context) -> Line(name, context.endpoints.joinToString().ifEmpty { null }, runCatching { config.resolve(name) }.exceptionOrNull()?.txt()) })
    }
  }
}
