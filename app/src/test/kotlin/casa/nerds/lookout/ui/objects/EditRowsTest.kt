package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.kube.ObjectEdits.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

class EditRowsTest {
  private val kinds = listOf(Kind.IMAGE, Kind.FIELD, Kind.LABEL)

  @Test
  fun theFormOfAllTheFieldsTakesThePlaceOfTheOneOfASpecField() {
    assertEquals(listOf(Kind.IMAGE, null, Kind.LABEL), editRows(kinds, form = true, credential = false))
  }

  @Test
  fun aSpecFieldStaysWithoutThatForm() {
    assertEquals(kinds, editRows(kinds, form = false, credential = false))
  }

  @Test
  fun aSpecFieldStaysForACredentialTheFormLeavesOut() {
    assertEquals(listOf(Kind.IMAGE, Kind.FIELD, null, Kind.LABEL), editRows(kinds, form = true, credential = true))
  }

  @Test
  fun aKindWithoutSpecFieldsHasTheFormLast() {
    assertEquals(listOf(Kind.DATA, null), editRows(listOf(Kind.DATA), form = true, credential = false))
  }
}
