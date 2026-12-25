package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.WritePart
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.VeleroFileKey
import casa.nerds.lookout.text.en
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the changes of the integrations tell the sheet and the page that draw them. */
class ModuleWritesTest {

  private val now = Instant.parse("2026-12-09T01:15:00Z")

  private fun ModuleWrite.options() = parts.filterIsInstance<WritePart.Options>().flatMap { it.options }

  private fun ModuleWrite.names() = parts.filterIsInstance<WritePart.Names>().map { it.line.en() }

  @Test
  fun eachSwitchOfASyncTurnsItsOwnOption() {
    val sync = ArgoWrites.Sync("argocd", "shop", "main")
    assertEquals(listOf(R.string.write_option_prune, R.string.write_option_preview, R.string.write_option_out_of_sync, R.string.write_option_force), sync.options().map { it.label })
    assertTrue(sync.options().none { it.on })
    assertEquals(listOf(sync.copy(prune = true), sync.copy(preview = true), sync.copy(outOfSyncOnly = true), sync.copy(force = true)), sync.options().map { it.toggled })
    val pruned = sync.copy(prune = true).options().first()
    assertTrue(pruned.on)
    assertEquals("a second tap turns it off", sync, pruned.toggled)
  }

  @Test
  fun aSwitchShowsOnlyWhereItDoesSomething() {
    val release = FluxWrites.Reconcile("/p", "media", "a", FluxWrites.Of.RELEASE)
    assertEquals(listOf(release.copy(force = true)), release.options().map { it.toggled })
    assertTrue("only a HelmRelease is forced", release.copy(of = FluxWrites.Of.KUSTOMIZATION).parts.isEmpty())
    val made = FluxWrites.Reconcile("/p", "media", "a", FluxWrites.Of.KUSTOMIZATION, Ref("GitRepository", "media", "home"))
    assertEquals(listOf(R.string.write_option_fetch to true), made.options().map { it.label to it.on })
    assertEquals(listOf(made.copy(fetchFirst = false)), made.options().map { it.toggled })
    val maintenance = KopiurWrites.Run("/p", "media", "primary", "Maintenance", full = false, at = "")
    assertEquals(listOf(maintenance.copy(full = true)), maintenance.options().map { it.toggled })
    assertTrue("a replication has one way to run", maintenance.copy(kind = "SnapshotReplication").parts.isEmpty())
  }

  @Test
  fun aSwitchoverPicksItsNextPrimary() {
    val promote = CloudNativePgWrites.Promote("/p", "media", "pg", "pg-1", listOf("pg-2", "pg-3"), "pg-2")
    val pick = promote.parts.filterIsInstance<WritePart.Pick>().single()
    assertEquals(listOf("pg-2", "pg-3"), pick.choices)
    assertEquals("pg-2", pick.picked)
    assertEquals(promote.copy(instance = "pg-3"), pick.pick("pg-3"))
    assertEquals(listOf(WritePart.Risk(R.string.write_promote_risk)), promote.parts.filterIsInstance<WritePart.Risk>())
  }

  @Test
  fun whatIsMadeIsNamedWhenThePersonAsksAndOpenedAfter() {
    val backup = VeleroWrites.BackupNow("velero", "daily", "").askedAt(now)
    assertEquals("daily-20261209011500", backup.backup)
    assertTrue(backup.names().single().contains("daily-20261209011500"))
    assertEquals(ObjectKey("Backup", "velero", "daily-20261209011500", VeleroPages.GROUP), backup.made.key)
    assertEquals(ObjectKey("Restore", "velero", "b-20261209011500", VeleroPages.GROUP), VeleroWrites.Restore("velero", "b", "").askedAt(now).made.key)
    assertEquals(ObjectKey("Snapshot", "media", "photos-manual-20261209011500", KopiurPages.GROUP), KopiurWrites.BackupNow("media", "photos", "").askedAt(now).made.key)
    val restore = KopiurWrites.Restore("media", "s", "", "photos-data", "").askedAt(now)
    assertEquals("photos-data-restored-20261209011500", restore.target)
    assertEquals(ObjectKey("Restore", "media", "restore-s-20261209011500", KopiurPages.GROUP), restore.made.key)
    assertEquals("2026-12-09T01:15:00Z", KopiurWrites.Run("/p", "media", "primary", "Maintenance", full = false, at = "").askedAt(now).at)
    val sync = ArgoWrites.Sync("argocd", "shop", "main")
    assertEquals("a change that makes nothing keeps its names", sync, sync.askedAt(now))
    assertNull(sync.made)
  }

  @Test
  fun theFilesOfABackupAreFetchedNotChanged() {
    val log = VeleroWrites.Download("velero", "daily", "Backup", listOf(VeleroFiles.BACKUP_LOG, VeleroFiles.BACKUP_VOLUME_INFOS), "")
    assertEquals(VeleroFileKey(VeleroFile("velero", "daily", "Backup", VeleroFiles.BACKUP_LOG)), log.fetch.screen)
    assertEquals("velero backup logs daily", log.fetch.command.text)
    assertTrue(log.askedAt(now).request.startsWith("daily-"))
    assertNull(log.made)
    assertNull(VeleroWrites.BackupNow("velero", "daily", "").fetch)
  }

  @Test
  fun aBackupOfVeleroIsNotDeletedAsAnyObjectIs() {
    assertFalse(IntegrationModules.deletable("Backup", VeleroPages.GROUP))
    assertTrue(IntegrationModules.deletable("Restore", VeleroPages.GROUP))
    assertTrue(IntegrationModules.deletable("Backup", "postgresql.cnpg.io"))
    assertTrue(IntegrationModules.deletable("Pod", null))
  }

  @Test
  fun aChangeSaysWhereItsButtonGoes() {
    fun file(target: String) = VeleroWrites.Download("velero", "b", "Backup", listOf(target), "")
    val first = listOf(ArgoWrites.Sync("a", "b", null), ArgoWrites.Terminate("a", "b"), FluxWrites.Reconcile("/p", "a", "b", FluxWrites.Of.KUSTOMIZATION), file(VeleroFiles.BACKUP_LOG))
    assertTrue(first.all { it.leads })
    assertFalse(ArgoWrites.Refresh("a", "b", hard = false).leads)
    assertFalse(file(VeleroFiles.BACKUP_RESULTS).leads)
    val delete = VeleroWrites.DeleteBackup("velero", "b", "u")
    assertTrue(delete.destructive && delete.seldom)
    assertFalse(first.any { it.destructive || it.seldom })
  }

  @Test
  fun onlyASuspendOrAPauseIsHeldInGit() {
    assertTrue(listOf(FluxWrites.Suspend("/p", "a", "b", FluxWrites.Of.KUSTOMIZATION, suspend = true), VeleroWrites.Pause("/p", "a", "b", pause = true), KopiurWrites.Suspend("/p", "a", "b", "SnapshotPolicy", suspend = true), CloudNativePgWrites.SuspendSchedule("/p", "a", "b", suspend = true), ArgoRolloutsWrites.Pause("/p", "a", "b", pause = true)).all { it.heldInGit })
    // An annotation, a status, an operation or a new object: nothing Git holds.
    assertFalse(listOf(CrossplaneWrites.Pause("/p", "a", "b", pause = true), KedaWrites.Pause("/p", "a", "b", Keda.OBJECT, pause = true), CertManagerWrites.Renew("/p", "a", "b"), ArgoRolloutsWrites.Abort("/p", "a", "b", "c"), ArgoRolloutsWrites.Restart("/p", "a", "b", ArgoRolloutsWrites.Reach.TURNS, 1), ExternalSecretsWrites.Refresh("/p", "a", "b"), CloudNativePgWrites.Restart("/p", "a", "b"), ArgoWrites.Sync("a", "b", null), VeleroWrites.BackupNow("a", "b", "")).any { it.heldInGit })
  }
}
