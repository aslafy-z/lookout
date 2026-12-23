package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.navigation.LiveEdit
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.Owner
import casa.nerds.lookout.text.txt

/** What made an object through Crossplane. */
internal object CrossplaneOwners {
  /**
   * The composite that made [obj], whatever its kind, or the provider's Object where no composite
   * made that one. Reads that Object, only for an object the provider wrote.
   */
  suspend fun of(obj: MarkedObject, reads: OwnerReads): Owner? {
    Crossplane.composite(obj.raw)?.let { return owner(it, reads.pageOf(it), true) }
    val name = Crossplane.objectOf(obj.raw) ?: return null
    for (group in listOf(Crossplane.OBJECTS, Crossplane.CLUSTER_OBJECTS)) {
      val type = reads.typeOf(Crossplane.OBJECT, group) ?: continue
      if (type.namespaced && obj.namespace == null) continue
      val wrapper = runCatching { reads.kube.raw(type.path(obj.namespace, name)) }.getOrNull() ?: continue
      if (!Crossplane.holds(wrapper, obj.kind, obj.name)) continue
      val maker = Crossplane.composite(wrapper) ?: ObjectFacts.Owner(Crossplane.OBJECT, group, name)
      return owner(maker, reads.pageOf(maker), Crossplane.reverts(wrapper))
    }
    return null
  }

  /** [maker], which opens [page]; [reverts] says whether it puts back a change. */
  fun owner(maker: ObjectFacts.Owner, page: ObjectKey, reverts: Boolean): Owner {
    val label = txt(R.string.owner_object, maker.kind, maker.name)
    val edit =
      if (reverts) LiveEdit(txt(R.string.object_gitops_owner, label), txt(R.string.managed_reverted, label), txt(R.string.managed_crossplane_body, label))
      else LiveEdit(txt(R.string.object_gitops_owner_flux_left, label), txt(R.string.managed_left, label), txt(R.string.managed_crossplane_left_body, label))
    return Owner(IntegrationKind.CROSSPLANE, maker.name, label, page, edit, made = true)
  }
}
