package casa.nerds.lookout

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import casa.nerds.lookout.ui.machines.rememberFolderCount
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class FolderCountTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  // A folder may hold thousands of others, by their whole path: past 1 MB of saved state Android ends the app.
  @Test
  fun theSizesOfFoldersStayOutOfTheSavedState() {
    val saved = SaveableStateRegistry(restoredValues = null, canBeSaved = { true })
    rule.setContent {
      CompositionLocalProvider(LocalSaveableStateRegistry provides saved) {
        val _ = rememberFolderCount(data = null, node = "10.0.0.1", path = "/var/lib/containerd")
      }
    }
    rule.runOnIdle { assertEquals(emptyMap<String, List<Any?>>(), saved.performSave()) }
  }
}
