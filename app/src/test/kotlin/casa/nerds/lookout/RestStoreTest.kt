package casa.nerds.lookout

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import casa.nerds.lookout.navigation.ObjectKey
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestStoreTest {

  private class Page : ViewModel() {
    var cleared = false

    init {
      addCloseable { cleared = true }
    }
  }

  private val factory =
    object : ViewModelProvider.Factory {
      @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(modelClass: Class<T>): T = Page() as T
    }

  private fun RestStore.page(): Page = ViewModelProvider(this, factory)[Page::class.java]

  private val immich = ObjectKey("Deployment", "media", "immich")

  @Test
  fun theSamePageOfTheSameClusterKeepsItsViewModels() {
    val store = RestStore()
    store.show("staging", immich)
    val page = store.page()
    store.show("staging", immich)
    assertFalse(page.cleared)
  }

  @Test
  fun theSamePageOfAnotherClusterStartsAfresh() {
    val store = RestStore()
    store.show("staging", immich)
    val page = store.page()
    store.show("prod", immich)
    assertTrue(page.cleared)
  }

  @Test
  fun anotherPageStartsAfresh() {
    val store = RestStore()
    store.show("staging", immich)
    val page = store.page()
    store.show("staging", ObjectKey("Namespace", null, "media"))
    assertTrue(page.cleared)
  }
}
