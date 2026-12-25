package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What the kubelet does around the command of a container, by the spec of its pod: the hooks it runs, how it stops it and when it starts it again. */
object ContainerHooks {
  /** The seconds a pod that asks for no other time has to stop. */
  const val USUAL_GRACE = 30L

  /** A command that only waits, as most `preStop` hooks do while the pod leaves its Services. */
  private val SLEEP = Regex("""(?:\S*sh -c )?(?:\S*/)?sleep (\d+)s?""")

  /** What the [container] of [podSpec] sets, a row each; one that keeps to the restart policy of its pod has no row for it. */
  fun rows(container: JsonElement?, podSpec: JsonElement?): List<Pair<Txt, Txt>> =
    listOfNotNull(
      restarts(container, podSpec)?.let { row(R.string.label_restart_policy, it) },
      container.at("lifecycle", "postStart")?.let(::hook)?.let { row(R.string.label_post_start, it) },
      container.at("lifecycle", "preStop")?.let { stop -> joined(" · ", hook(stop), wholeGrace(stop, podSpec)) }?.let { row(R.string.label_pre_stop, it) },
      container.text("lifecycle", "stopSignal")?.let { row(R.string.label_stop_signal, it) },
    )

  /** How long a pod of this [podSpec] has to stop once asked to go, when it asks for another time than most. */
  fun timeToStop(podSpec: JsonElement?): Pair<Txt, Txt>? = grace(podSpec).takeIf { it != USUAL_GRACE }?.let { row(R.string.label_time_to_stop, ObjectFacts.age(Duration.ofSeconds(it))) }

  private fun grace(podSpec: JsonElement?): Long = podSpec.text("terminationGracePeriodSeconds")?.toLongOrNull() ?: USUAL_GRACE

  private fun hook(hook: JsonElement): Txt? = hook.text("sleep", "seconds")?.toLongOrNull()?.let { txt(R.string.hook_sleep, it) } ?: ContainerProbes.asked(hook)?.let(::raw)

  /** Says of a `preStop` that waits as long as the pod has to stop, or longer, that it leaves its container no time: the kubelet kills that one 2 s later. */
  private fun wholeGrace(stop: JsonElement, podSpec: JsonElement?): Txt? {
    val command = stop.list("exec", "command").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(" ").trim()
    val waits = stop.text("sleep", "seconds")?.toLongOrNull() ?: SLEEP.matchEntire(command)?.groupValues?.get(1)?.toLongOrNull() ?: return null
    val given = grace(podSpec)
    return if (waits < given) null else txt(R.string.hook_whole_grace, ObjectFacts.age(Duration.ofSeconds(given)))
  }

  /** The restart policy of a container that has its own, then the exit codes it makes an exception for. Of a sidecar, its role says it. */
  private fun restarts(container: JsonElement?, podSpec: JsonElement?): Txt? {
    val own = container.text("restartPolicy") ?: return null
    val rules =
      container.list("restartPolicyRules").mapNotNull { rule ->
        val codes = rule.list("exitCodes", "values").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.ifEmpty { return@mapNotNull null }.joinToString(", ")
        val but = rule.text("exitCodes", "operator") == "NotIn"
        when (rule.text("action")) {
          "Restart" -> txt(if (but) R.string.restart_but_on else R.string.restart_on, codes)
          "RestartAllContainers" -> txt(if (but) R.string.restart_all_but_on else R.string.restart_all_on, codes)
          else -> null
        }
      }
    val sidecar = podSpec.list("initContainers").any { it.text("name") == container.text("name") }
    if (rules.isEmpty() && (sidecar || own == (podSpec.text("restartPolicy") ?: "Always"))) return null
    return (listOf(raw(own)) + rules).joined(" · ")
  }
}
