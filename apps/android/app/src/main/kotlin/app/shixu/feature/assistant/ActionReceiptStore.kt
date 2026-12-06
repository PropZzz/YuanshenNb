package app.shixu.feature.assistant

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

enum class ReceiptPhase { EXECUTING, APPLIED_UNSYNCED, APPLIED, UNCERTAIN, FAILED, REVERTING, REVERT_UNCERTAIN, REVERTED_UNSYNCED, REVERTED }
data class ActionReceipt(val phase: ReceiptPhase, val resourceId: String? = null, val expectedUpdatedAt: String? = null) {
    val canExecute: Boolean get() = phase == ReceiptPhase.FAILED
    val canMarkReverted: Boolean get() = phase == ReceiptPhase.REVERTED_UNSYNCED
    val canMarkApplied: Boolean get() = phase == ReceiptPhase.APPLIED_UNSYNCED
}

/** Stores only confirmation receipts, never API keys, media, conversation text or proposal payloads. */
@Singleton
class PersistentActionReceiptStore @Inject constructor(@ApplicationContext context: Context) : ActionReceiptStore {
    private val prefs = context.getSharedPreferences("assistant_action_receipts", Context.MODE_PRIVATE)
    override fun get(owner: String, proposal: String): ActionReceipt? = prefs.getString("$owner:$proposal", null)?.let(::decodeActionReceipt)
    override fun put(owner: String, proposal: String, receipt: ActionReceipt) {
        check(prefs.edit().putString("$owner:$proposal", encodeActionReceipt(receipt)).commit()) { "无法保存确认回执，请检查设备存储空间" }
    }
}
interface ActionReceiptStore {
    fun get(owner: String, proposal: String): ActionReceipt?
    fun put(owner: String, proposal: String, receipt: ActionReceipt)
}
class InMemoryActionReceiptStore : ActionReceiptStore {
    private val values = mutableMapOf<Pair<String, String>, ActionReceipt>()
    override fun get(owner: String, proposal: String) = values[owner to proposal]
    override fun put(owner: String, proposal: String, receipt: ActionReceipt) { values[owner to proposal] = receipt }
}

internal fun encodeActionReceipt(receipt: ActionReceipt): String = "${receipt.phase.name}|${receipt.resourceId.orEmpty()}|${receipt.expectedUpdatedAt.orEmpty()}"
internal fun decodeActionReceipt(raw: String): ActionReceipt {
    val parts = raw.split('|', limit = 3)
    return runCatching { ActionReceipt(ReceiptPhase.valueOf(parts[0]), parts.getOrNull(1)?.ifEmpty { null }, parts.getOrNull(2)?.ifEmpty { null }) }.getOrElse { ActionReceipt(ReceiptPhase.UNCERTAIN) }
}
