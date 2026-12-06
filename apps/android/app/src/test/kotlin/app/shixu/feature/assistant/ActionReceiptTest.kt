package app.shixu.feature.assistant

import org.junit.Assert.*
import org.junit.Test

class ActionReceiptTest {
    @Test fun `persisted undo receipts retain exact versions across restart and read legacy formats`() {
        val exact = "2026-12-06T09:10:11.123456789Z"
        for (phase in ReceiptPhase.entries) {
            val receipt = ActionReceipt(phase, "resource", exact)
            assertEquals(receipt, decodeActionReceipt(encodeActionReceipt(receipt)))
        }
        assertEquals(ActionReceipt(ReceiptPhase.APPLIED, "old"), decodeActionReceipt("APPLIED|old"))
        assertEquals(ReceiptPhase.UNCERTAIN, decodeActionReceipt("corrupt|value")?.phase)
        assertFalse(decodeActionReceipt("REVERTING-broken|resource")!!.canExecute)
    }

    @Test fun `undo receipt phases never reexecute business and only sync after success`() {
        for (phase in listOf(ReceiptPhase.REVERTING, ReceiptPhase.REVERT_UNCERTAIN, ReceiptPhase.REVERTED_UNSYNCED, ReceiptPhase.REVERTED)) {
            val receipt = ActionReceipt(phase, "resource")
            assertFalse(receipt.canExecute)
            assertFalse(receipt.canMarkApplied)
            assertEquals(phase == ReceiptPhase.REVERTED_UNSYNCED, receipt.canMarkReverted)
        }
    }

    @Test fun `completed mutation cannot run again while proposal status update is pending`() {
        val receipts = InMemoryActionReceiptStore()
        receipts.put("owner-a", "proposal", ActionReceipt(ReceiptPhase.APPLIED_UNSYNCED, "resource"))
        assertFalse(receipts.get("owner-a", "proposal")!!.canExecute)
        assertTrue(receipts.get("owner-a", "proposal")!!.canMarkApplied)
        assertNull(receipts.get("owner-b", "proposal"))
    }

    @Test fun `interrupted and uncertain mutations require calendar verification before any retry`() {
        assertFalse(ActionReceipt(ReceiptPhase.EXECUTING).canExecute)
        assertFalse(ActionReceipt(ReceiptPhase.UNCERTAIN).canExecute)
        assertFalse(ActionReceipt(ReceiptPhase.UNCERTAIN).canMarkApplied)
    }
}
