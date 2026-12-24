package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.SavedFrom
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The new Cluster written from a Backup, held to the examples of CloudNativePG's page on recovery. */
class CloudNativePgRecoveryTest {
  private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

  private fun backup(spec: String, status: String, phase: String = "completed"): JsonObject =
    json(
      """{"apiVersion":"postgresql.cnpg.io/v1","kind":"Backup","metadata":{"name":"pg-20261224","namespace":"shop"},
        "spec":{"cluster":{"name":"pg"}$spec},"status":{"phase":"$phase"$status}}"""
    )

  private val byPlugin =
    backup(""","method":"plugin","pluginConfiguration":{"name":"barman-cloud.cloudnative-pg.io"}""", ""","method":"plugin","backupId":"20261224T020000"""")

  private fun bySnapshot(online: Boolean, elements: String) = backup(""","method":"volumeSnapshot"""", ""","method":"volumeSnapshot","online":$online,"snapshotBackupStatus":{"elements":[$elements]}""")

  private val data = """{"name":"pg-20261224","type":"PG_DATA"}"""

  private fun cluster(more: String): SavedFrom =
    SavedFrom(
      json(
        """{"metadata":{"name":"pg","namespace":"shop"},"spec":{"instances":3,"imageName":"registry.example.com/postgresql:18","storage":{"size":"20Gi","storageClass":"fast"},
          "bootstrap":{"initdb":{"database":"orders","owner":"orders","encoding":"UTF8"}},"managed":{"roles":[{"name":"reader"}]}$more}}"""
      )
    )

  private val archived =
    cluster(""","plugins":[{"name":"barman-cloud.cloudnative-pg.io","isWALArchiver":true,"parameters":{"barmanObjectName":"nightly"}}],"backup":{"retentionPolicy":"30d"}""")

  private fun JsonObject.recovery(): JsonElement? = at("spec", "bootstrap", "recovery")

  @Test
  fun aBackupOfThePluginIsRecoveredFromItsObjectStore() {
    val draft = CloudNativePgRecovery.cluster(byPlugin, archived)!!
    assertEquals("Recover into a new cluster", draft.label.en())
    assertEquals(
      json(
        """{"apiVersion":"postgresql.cnpg.io/v1","kind":"Cluster","metadata":{"name":"pg-recovered","namespace":"shop"},"spec":{
          "bootstrap":{"recovery":{"source":"origin","recoveryTarget":{"backupID":"20261224T020000"},"database":"orders","owner":"orders"}},
          "externalClusters":[{"name":"origin","plugin":{"name":"barman-cloud.cloudnative-pg.io","parameters":{"barmanObjectName":"nightly","serverName":"pg"}}}],
          "instances":3,"imageName":"registry.example.com/postgresql:18","storage":{"size":"20Gi","storageClass":"fast"}}}"""
      ),
      draft.obj,
    )
    assertEquals(
      listOf(
        "A new cluster is made, pg is not touched. Apps reach the new one as pg-recovered-rw, with the secret pg-recovered-app.",
        "It has no backups of its own yet: in the same place, they would mix with those of pg. Give them another serverName.",
        "What was archived since the backup is replayed, up to now. To stop before, add recoveryTarget.targetTime.",
      ),
      draft.notes.map { it.en() },
    )
  }

  @Test
  fun aTextWithNothingLeftToSetSaysTheFirstThingToKnow() {
    val draft = CloudNativePgRecovery.cluster(byPlugin, archived)!!
    assertEquals(emptyList<String>(), draft.fill.map { it.en() })
    assertEquals(draft.notes.take(1), draft.said)
    assertEquals(draft.notes.drop(1), draft.folded)
  }

  @Test
  fun aSecretOfItsOwnIsKept() {
    val from = SavedFrom(json("""{"spec":{"instances":1,"storage":{"size":"1Gi"},"superuserSecret":{"name":"pg-super"},"bootstrap":{"recovery":{"source":"older","database":"orders","owner":"orders","secret":{"name":"orders-login"}}}}}"""))
    val draft = CloudNativePgRecovery.cluster(byPlugin, from)!!
    assertEquals("orders-login", draft.obj.recovery().text("secret", "name"))
    assertEquals("the source is that of this backup", "origin", draft.obj.recovery().text("source"))
    assertEquals("pg-super", draft.obj.text("spec", "superuserSecret", "name"))
    assertEquals("A new cluster is made, pg is not touched. Apps reach the new one as pg-recovered-rw.", draft.notes.first().en())
  }

  @Test
  fun aClusterThatIsGoneGivesItsNameBack() {
    val draft = CloudNativePgRecovery.cluster(byPlugin, SavedFrom(null, gone = true))!!
    assertEquals("pg", draft.obj.text("metadata", "name"))
    assertEquals("", draft.obj.text("spec", "storage", "size"))
    assertEquals(json("""{"barmanObjectName":"","serverName":"pg"}"""), draft.obj.list("spec", "externalClusters").single().at("plugin", "parameters"))
    val fill = listOf("Set its size, and its image when it is not the default one.", "Set barmanObjectName, the ObjectStore that holds the backup.")
    assertEquals(fill, draft.fill.map { it.en() })
    // What to do stands over the text, what to know is one tap away.
    assertEquals(fill, draft.said.map { it.en() })
    assertEquals("pg is gone: the new cluster takes its name, so the apps find it again.", draft.folded.first().en())
    assertEquals(draft.notes, draft.folded)
    // Not read is not gone.
    assertEquals("pg-recovered", CloudNativePgRecovery.cluster(byPlugin, SavedFrom(null))!!.obj.text("metadata", "name"))
  }

  @Test
  fun aSnapshotTakenWhilePostgresqlRanNeedsTheArchive() {
    val draft = CloudNativePgRecovery.cluster(bySnapshot(online = true, data), archived)!!
    assertEquals(
      json("""{"volumeSnapshots":{"storage":{"name":"pg-20261224","kind":"VolumeSnapshot","apiGroup":"snapshot.storage.k8s.io"}},"source":"origin","database":"orders","owner":"orders"}"""),
      draft.obj.recovery(),
    )
    val alone = CloudNativePgRecovery.cluster(bySnapshot(online = true, data), cluster(""))!!
    assertNull(alone.obj.recovery().text("source"))
    assertNull(alone.obj.at("spec", "externalClusters"))
    assertEquals("It was taken while PostgreSQL ran, so it needs the WAL archived since: name that archive as the source, under externalClusters.", alone.fill.single().en())
  }

  @Test
  fun aSnapshotTakenWithPostgresqlStoppedStandsAlone() {
    val elements = data + """,{"name":"pg-20261224-wal","type":"PG_WAL"},{"name":"pg-20261224-logs","type":"PG_TABLESPACE","tablespaceName":"logs"}"""
    val draft = CloudNativePgRecovery.cluster(bySnapshot(online = false, elements), archived)!!
    fun ref(name: String) = """{"name":"$name","kind":"VolumeSnapshot","apiGroup":"snapshot.storage.k8s.io"}"""
    assertEquals(
      json("""{"storage":${ref("pg-20261224")},"walStorage":${ref("pg-20261224-wal")},"tablespaceStorage":{"logs":${ref("pg-20261224-logs")}}}"""),
      draft.obj.recovery().at("volumeSnapshots"),
    )
    assertNull(draft.obj.recovery().text("source"))
    assertEquals(2, draft.notes.size)
  }

  @Test
  fun aBackupTheOperatorMadeItselfIsNamedAndSaysWhereItIsRefused() {
    val draft = CloudNativePgRecovery.cluster(backup("", ""), cluster(""))!!
    assertEquals(json("""{"backup":{"name":"pg-20261224"},"database":"orders","owner":"orders"}"""), draft.obj.recovery())
    assertEquals("CloudNativePG 1.32 and later refuse this backup, made without the Barman Cloud plugin: there, recover from its place through an ObjectStore.", draft.notes.last().en())
  }

  @Test
  fun aBackupThatDidNotCompleteRecoversNothing() {
    for (phase in listOf("failed", "running", "")) assertNull(phase, CloudNativePgRecovery.cluster(backup("", "", phase), archived))
  }
}
