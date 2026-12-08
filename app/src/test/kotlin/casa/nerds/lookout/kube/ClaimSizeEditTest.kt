package casa.nerds.lookout.kube

import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.en
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ClaimSizeEditTest {

  private fun claim(phase: String = "Bound", storage: String = "20Gi") =
    KubeClient.json.decodeFromString(
      JsonObject.serializer(),
      """{"apiVersion":"v1","kind":"PersistentVolumeClaim","metadata":{"name":"data-db-0","namespace":"shop","resourceVersion":"7"},
         "spec":{"storageClassName":"fast","resources":{"requests":{"storage":"$storage"}}},"status":{"phase":"$phase","capacity":{"storage":"$storage"}}}""",
    )

  private fun refusal(o: JsonObject, edit: ObjectEdit) = ObjectEdits.refusal(o, edit)?.en()

  private fun blocked(e: ObjectEdits.Expansion) = ObjectEdits.sizeBlocked(e)?.en()

  @Test
  fun aClaimTakesSizeFirst() {
    assertEquals(listOf(ObjectEdits.Kind.SIZE, ObjectEdits.Kind.LABEL, ObjectEdits.Kind.ANNOTATION), ObjectEdits.kinds("", "PersistentVolumeClaim"))
    assertEquals("20Gi", ObjectEdits.size(claim()))
  }

  @Test
  fun aClaimOnlyGrows() {
    assertNull(refusal(claim(), ObjectEdit.Size("30Gi")))
    assertNull("decimal units compare by their bytes", refusal(claim(), ObjectEdit.Size("22G")))
    assertEquals("A claim never shrinks: give more than 20Gi.", refusal(claim(), ObjectEdit.Size("10Gi")))
    assertEquals("A claim never shrinks: give more than 20Gi.", refusal(claim(), ObjectEdit.Size("21G")))
    assertEquals("The claim asks for 20Gi already.", refusal(claim(), ObjectEdit.Size("20480Mi")))
  }

  @Test
  fun aSizeMustReadAsOneAndTheClaimBeBound() {
    assertEquals("big is not a size. Write it as 20Gi or 500Gi.", refusal(claim(), ObjectEdit.Size("big")))
    assertEquals("30 Gi is not a size. Write it as 20Gi or 500Gi.", refusal(claim(), ObjectEdit.Size("30 Gi")))
    assertEquals("Only a bound claim can grow.", refusal(claim(phase = "Pending"), ObjectEdit.Size("30Gi")))
  }

  @Test
  fun theSizeIsAMergePatchHeldToTheVersionRead() {
    val patch = ObjectEdits.patch(claim(), ObjectEdit.Size("30Gi"), "7")
    assertEquals("""{"metadata":{"resourceVersion":"7"},"spec":{"resources":{"requests":{"storage":"30Gi"}}}}""", patch.body)
    assertEquals(false, patch.strategic)
    assertEquals(false, patch.json)
    assertThrows(TxtException::class.java) { ObjectEdits.patch(claim(), ObjectEdit.Size("30Gi"), "6") }
  }

  @Test
  fun theStorageClassSaysWhetherAClaimMayGrow() {
    assertNull(blocked(ObjectEdits.Expansion("fast", true)))
    assertNull("a class that cannot be read leaves it to the dry run", blocked(ObjectEdits.Expansion("fast", null)))
    assertEquals("StorageClass standard does not allow expansion", blocked(ObjectEdits.Expansion("standard", false)))
    val byHand = "Bound to a volume made by hand, without a StorageClass: it cannot grow"
    assertEquals(byHand, blocked(ObjectEdits.Expansion("", null)))
    assertEquals(byHand, blocked(ObjectEdits.Expansion(null, null)))
  }
}
