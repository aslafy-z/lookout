package casa.nerds.lookout

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.integrations.ArgoOpStage
import casa.nerds.lookout.integrations.ArgoSyncProgress
import casa.nerds.lookout.integrations.ArgoTold
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.ui.integrations.ProgressLine
import casa.nerds.lookout.ui.integrations.argoNotice
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** What the line above the action bar of an Argo CD app says of a sync asked from its page, once Argo CD has applied it. */
class ArgoNoticeTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val ended =
    ArgoSyncProgress(
      stage = ArgoOpStage.SUCCEEDED,
      automated = false,
      message = null,
      startedAt = Instant.parse("2026-12-24T14:50:00Z"),
      finishedAt = Instant.parse("2026-12-24T14:50:40Z"),
      synced = 5,
      total = 5,
      step = null,
      wave = null,
      tasks = emptyList(),
      revisions = listOf("4be1a7f000000000000000000000000000000000"),
    )

  @Test
  fun theLineGoesOnUntilTheAppHasSettled() {
    var health by mutableStateOf<String?>(null)
    var settling by mutableStateOf(true)
    lateinit var line: ProgressLine
    rule.setContent { line = argoNotice(ArgoTold(ended, null, null, askedHere = true, health = health, settling = settling))!! }
    fun said(of: String?): String {
      health = of
      rule.waitForIdle()
      return (line.notice.title as Txt.Raw).value
    }
    assertEquals("Synced to 4be1a7f", said(null))
    assertEquals(Tone.NEUTRAL, line.notice.tone)
    assertTrue(line.inFlight)
    assertEquals("Synced to 4be1a7f · Progressing", said("Progressing"))
    assertEquals(Tone.NEUTRAL, line.notice.tone)
    assertTrue(line.inFlight)
    settling = false
    assertEquals("Synced to 4be1a7f · Healthy", said("Healthy"))
    assertEquals(Tone.POSITIVE, line.notice.tone)
    assertFalse(line.inFlight)
    assertEquals("Synced to 4be1a7f · Degraded", said("Degraded"))
    assertEquals(Tone.CRITICAL, line.notice.tone)
    assertFalse(line.inFlight)
    // Paused by hand, or a health Argo CD cannot tell: neither good nor bad.
    assertEquals("Synced to 4be1a7f · Suspended", said("Suspended"))
    assertEquals(Tone.NEUTRAL, line.notice.tone)
    assertFalse(line.inFlight)
    // Nothing said the health in time: the line no longer says that the page waits.
    assertEquals("Synced to 4be1a7f", said(null))
    assertFalse(line.inFlight)
  }
}
