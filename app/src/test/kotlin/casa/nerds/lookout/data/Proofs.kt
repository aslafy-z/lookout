package casa.nerds.lookout.data

/** A proof as the device unlock gives one, fresh now: tests may make one, the app only through `requireUnlock`. */
internal fun freshProof() = Unlocked(Unlocked.now())
