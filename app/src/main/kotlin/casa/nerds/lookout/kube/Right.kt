package casa.nerds.lookout.kube

/** A request the app would send, as the rules of a namespace name it: [verb] on the [resource] (`deployments/scale` for a subresource) of the API [group]. [name] is its object, null when it is not picked yet. */
data class Right(val verb: String, val group: String, val resource: String, val name: String? = null) {
  companion object {
    /** Any of these opens a shell: the API server asks for the first since Kubernetes 1.35, for the second before. */
    val SHELL = listOf(Right("create", "", "pods/exec"), Right("get", "", "pods/exec"))

    /** Any of these forwards a port, as for [SHELL]. */
    val FORWARD = listOf(Right("create", "", "pods/portforward"), Right("get", "", "pods/portforward"))
    val DEBUG = Right("patch", "", "pods/ephemeralcontainers")

    /** [verb] on the object at [path], or on its [sub]resource; null when [path] names no object. */
    fun on(path: String, verb: String = "patch", sub: String? = null): Right? {
      val parts = path.trim('/').split('/')
      val (group, rest) =
        when (parts.first()) {
          "api" -> "" to parts.drop(2)
          "apis" -> parts.getOrElse(1) { return null } to parts.drop(3)
          else -> return null
        }
      // The path of a Namespace is where those of its objects start.
      val (resource, name) = (if (rest.size > 2 && rest.first() == "namespaces") rest.drop(2) else rest).takeIf { it.size >= 2 } ?: return null
      return Right(verb, group, listOfNotNull(resource, sub).joinToString("/"), name)
    }

    /** What [action] on the object at [path] asks for; null when that is not known, as for a change of an integration. */
    fun of(action: WriteAction, path: String): Right? =
      when (action) {
        is WriteAction.Scale -> on(path, sub = "scale")
        is WriteAction.Delete -> on(path, "delete")
        is WriteAction.RunCronJob -> Right("create", "batch", "jobs")
        is WriteAction.Restart,
        is WriteAction.Rollback,
        is WriteAction.RolloutPause,
        is WriteAction.CronSuspend,
        is WriteAction.AutoscalerRange,
        is WriteAction.Cordon -> on(path)
        else -> null
      }
  }
}
