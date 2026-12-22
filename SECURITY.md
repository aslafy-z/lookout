# Security

Lookout holds the credentials of clusters and updates itself, so a hole in it
matters. Please report one in private:
[open a security advisory](https://github.com/aslafy-z/lookout/security/advisories/new).
Only the maintainer and you can read it. Do not open a public issue for it.

Say which build you used (Settings, About), on which Android version, and the
steps. Leave out real cluster names, addresses and credentials: a throwaway
cluster shows the same thing.

## What counts

- A way to read what the device keeps: kubeconfigs, talosconfigs, tokens,
  the last state of a cluster.
- A way past the app lock, past the unlock or the confirmation a change needs,
  or past a cluster set read-only.
- A request sent to another server, machine or object than the one on screen,
  through a `lookout://` link or an imported file included.
- An update installed that this repository did not publish.

A device that is rooted or already unlocked in someone else's hands, and what
a credential is allowed to do in its own cluster, are out of scope.

## Which builds get the fix

The newest one of each channel. A fix is in Lookout Edge as soon as it is on
`main`, and in the next stable release; older builds get none. The advisory is
published once a build with the fix is out.
