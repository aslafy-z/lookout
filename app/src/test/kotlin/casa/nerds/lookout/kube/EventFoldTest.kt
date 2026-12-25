package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Test

class EventFoldTest {

  @Test
  fun anEventKeepsTheGroupOfItsObject() {
    fun about(kind: String, apiVersion: String?) =
      KubeEvent(ObjectMeta(name = "e", uid = "$kind-$apiVersion"), ObjectReference(kind = kind, name = "web", namespace = "shop", apiVersion = apiVersion), reason = "R", type = "Warning", lastTimestamp = "2026-12-04T13:00:00Z")
    fun group(kind: String, apiVersion: String?) = EventFold.rows(listOf(about(kind, apiVersion)), warningsOnly = false, foldRepeats = true).single().objectGroup
    // A built-in kind is told by its name alone, as everywhere else.
    assertEquals(listOf(null, null, null), listOf(group("Service", "v1"), group("Deployment", "apps/v1"), group("Service", null)))
    assertEquals("serving.knative.dev", group("Service", "serving.knative.dev/v1"))
    // Two objects that share a kind and a name are two rows, with no uid to tell them apart.
    assertEquals(2, EventFold.rows(listOf(about("Service", "v1"), about("Service", "serving.knative.dev/v1")), warningsOnly = false, foldRepeats = true).size)
    // The StatefulSet of another group is no workload Now counts.
    assertEquals(1, EventFold.lastWorkloadWarnings(listOf(about("StatefulSet", "apps/v1"))).size)
    assertEquals(0, EventFold.lastWorkloadWarnings(listOf(about("StatefulSet", "apps.kruise.io/v1beta1"))).size)
  }

  private fun event(
    uid: String,
    reason: String,
    type: String = "Warning",
    objectUid: String = "pod-1",
    count: Int? = null,
    last: String,
  ) =
    KubeEvent(
      metadata = ObjectMeta(name = uid, namespace = "media", uid = uid),
      involvedObject = ObjectReference(kind = "Pod", name = "immich-ml", namespace = "media", uid = objectUid),
      reason = reason,
      message = "msg $uid",
      type = type,
      count = count,
      lastTimestamp = last,
    )

  @Test
  fun aMessageLeavesOutThePodItIsAbout() {
    fun said(message: String) = EventFold.rows(listOf(event("a", "BackOff", last = "2026-12-04T12:00:00Z").copy(message = message)), warningsOnly = false, foldRepeats = true).single().message
    val uid = "a36b77d5-ea43-4aa7-9256-5eba3b2aa23d"
    assertEquals("Back-off restarting failed container app", said("Back-off restarting failed container app in pod immich-ml_media($uid)"))
    assertEquals(
      "Error syncing pod, skipping: \"back-off 5m0s restarting failed container=app\"",
      said("Error syncing pod, skipping: \"back-off 5m0s restarting failed container=app pod=immich-ml_media($uid)\""),
    )
    // Another pod is news.
    assertEquals("Preempted by pod web-1_shop($uid)", said("Preempted by pod web-1_shop($uid)"))
  }

  @Test
  fun aRunStartedByHandIsNoWarning() {
    fun warnings(kind: String, reason: String): Int {
      val at = event("a", reason, last = "2026-12-04T12:00:00Z")
      return EventFold.rows(listOf(at.copy(involvedObject = at.involvedObject.copy(kind = kind))), warningsOnly = true, foldRepeats = true).size
    }
    assertEquals(0, warnings("CronJob", "UnexpectedJob"))
    assertEquals(1, warnings("CronJob", "MissSchedule"))
    assertEquals("a reason of another controller", 1, warnings("Backup", "UnexpectedJob"))
  }

  @Test
  fun keepsTheEventsOfOneObjectAmongThoseOfItsName() {
    val events = listOf(event("a", "Killing", objectUid = "pod-0", last = "2026-12-04T12:00:00Z"), event("b", "Started", objectUid = "pod-1", last = "2026-12-04T13:00:00Z"))
    assertEquals(listOf("b"), EventFold.about(events, "pod-1").map { it.metadata.name })
    assertEquals(emptyList<KubeEvent>(), EventFold.about(events, ""))
    // Several objects at once, as a workload and its pods; an event that names no object is about none.
    assertEquals(listOf("a", "b"), EventFold.about(events + event("c", "Killing", objectUid = "", last = "2026-12-04T13:00:00Z"), setOf("web", "pod-0", "pod-1")).map { it.metadata.name })
  }

  @Test
  fun anEventOfAClusterWideObjectNamesNoNamespace() {
    // The API server keeps the events of cluster-wide objects in "default"; the object has none.
    fun of(kind: String, namespace: String?) =
      KubeEvent(ObjectMeta(name = "e-$kind", namespace = "default", uid = "e-$kind"), ObjectReference(kind = kind, name = "x", namespace = namespace, uid = "u-$kind"), reason = "R", lastTimestamp = "2026-12-04T13:00:00Z")
    val rows = EventFold.rows(listOf(of("PersistentVolume", null), of("Node", ""), of("ClusterIssuer", null), of("Pod", "media")), warningsOnly = false, foldRepeats = true)
    assertEquals(mapOf("PersistentVolume" to null, "Node" to null, "ClusterIssuer" to null, "Pod" to "media"), rows.associate { it.objectKind to it.namespace })
  }

  @Test
  fun foldsSameReasonOnSameObjectAndAddsCounts() {
    val rows =
      EventFold.rows(
        listOf(
          event("a", "BackOff", count = 3, last = "2026-12-04T13:00:00Z"),
          event("b", "BackOff", count = 4, last = "2026-12-04T14:06:00Z"),
        ),
        warningsOnly = false,
        foldRepeats = true,
      )
    assertEquals(1, rows.size)
    assertEquals(7, rows[0].occurrences)
    assertEquals("msg b", rows[0].message)
  }

  @Test
  fun aFoldedRowKeepsItsKeyWhenARepeatArrives() {
    // The list keeps its place, its marked row and its opened messages by key: a repeat of an event is the same row.
    fun rows(vararg events: KubeEvent) = EventFold.rows(events.toList(), warningsOnly = false, foldRepeats = true)
    val alone = rows(event("a", "BackOff", last = "2026-12-04T13:00:00Z"))
    val repeated = rows(event("a", "BackOff", last = "2026-12-04T13:00:00Z"), event("b", "BackOff", last = "2026-12-04T14:06:00Z"))
    assertEquals(alone.single().key, repeated.single().key)
  }

  @Test
  fun keepsRowsApartWhenNotFolding() {
    val rows =
      EventFold.rows(
        listOf(
          event("a", "BackOff", last = "2026-12-04T13:00:00Z"),
          event("b", "BackOff", last = "2026-12-04T14:06:00Z"),
        ),
        warningsOnly = false,
        foldRepeats = false,
      )
    assertEquals(listOf("b", "a"), rows.map { it.key })
  }

  @Test
  fun warningsOnlyDropsNormalEvents() {
    val rows =
      EventFold.rows(
        listOf(
          event("a", "Pulled", type = "Normal", last = "2026-12-04T13:00:00Z"),
          event("b", "BackOff", last = "2026-12-04T13:01:00Z"),
        ),
        warningsOnly = true,
        foldRepeats = true,
      )
    assertEquals(listOf("BackOff"), rows.map { it.reason })
  }

  @Test
  fun newestFirstAcrossObjects() {
    val rows =
      EventFold.rows(
        listOf(
          event("a", "FailedScheduling", objectUid = "pod-2", last = "2026-12-04T13:58:00Z"),
          event("b", "BackOff", objectUid = "pod-1", last = "2026-12-04T14:06:00Z"),
        ),
        warningsOnly = false,
        foldRepeats = true,
      )
    assertEquals(listOf("BackOff", "FailedScheduling"), rows.map { it.reason })
  }

  @Test
  fun anEventReadFromJsonKnowsWhenItWasSeen() {
    val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    val text =
      """{"metadata":{"name":"a","uid":"a","creationTimestamp":"2026-12-04T10:00:00Z"},"reason":"BackOff","type":"Warning",
         "firstTimestamp":"2026-12-04T11:00:00Z","lastTimestamp":"2026-12-04T12:00:00Z","series":{"count":4,"lastObservedTime":"2026-12-04T13:00:00.000000Z"}}"""
    val e = json.decodeFromString(KubeEvent.serializer(), text)
    assertEquals(java.time.Instant.parse("2026-12-04T13:00:00Z"), e.lastSeen)
    assertEquals(java.time.Instant.parse("2026-12-04T11:00:00Z"), e.firstSeen)
    // The times are worked out from the fields, never stored with them.
    assertEquals(e, json.decodeFromString(KubeEvent.serializer(), json.encodeToString(KubeEvent.serializer(), e)))
    assertEquals(false, "lastSeen" in json.encodeToString(KubeEvent.serializer(), e))
  }

  @Test
  fun anEventWithoutAReadableTimeFallsBackInOrder() {
    val created = KubeEvent(metadata = ObjectMeta(name = "a", uid = "a", creationTimestamp = "2026-12-04T10:00:00Z"), lastTimestamp = "not a time")
    assertEquals(java.time.Instant.parse("2026-12-04T10:00:00Z"), created.lastSeen)
    assertEquals(created.lastSeen, created.firstSeen)
    assertEquals(null, KubeEvent(metadata = ObjectMeta(name = "b", uid = "b")).lastSeen)
    // A copy with another time is seen at that time.
    assertEquals(java.time.Instant.parse("2026-12-04T15:00:00Z"), created.copy(lastTimestamp = "2026-12-04T15:00:00Z").lastSeen)
  }

  @Test
  fun aFoldedRowStartsAtItsOldestEvent() {
    val rows =
      EventFold.rows(
        listOf(
          event("a", "BackOff", last = "2026-12-04T13:00:00Z").copy(firstTimestamp = "2026-12-04T09:00:00Z"),
          event("b", "BackOff", last = "2026-12-04T14:06:00Z").copy(firstTimestamp = "2026-12-04T12:00:00Z"),
          event("c", "BackOff", last = "2026-12-04T08:00:00Z"),
        ),
        warningsOnly = false,
        foldRepeats = true,
      )
    assertEquals(java.time.Instant.parse("2026-12-04T08:00:00Z"), rows.single().firstSeen)
    assertEquals(java.time.Instant.parse("2026-12-04T14:06:00Z"), rows.single().lastSeen)
  }

  @Test
  fun warningsSinceKeepsTheRecentWarnings() {
    val events =
      listOf(
        event("a", "BackOff", last = "2026-12-04T13:00:00Z"),
        event("b", "BackOff", last = "2026-12-04T14:06:00Z"),
        event("c", "Pulled", type = "Normal", last = "2026-12-04T14:07:00Z"),
      )
    assertEquals(listOf("b"), EventFold.warningsSince(events, java.time.Instant.parse("2026-12-04T14:00:00Z")).map { it.metadata.name })
  }

  @Test
  fun seriesCountWinsOverDeprecatedCount() {
    val e = event("a", "BackOff", count = 1, last = "2026-12-04T13:00:00Z").copy(series = EventSeries(count = 9))
    assertEquals(9, e.occurrences)
  }
}
