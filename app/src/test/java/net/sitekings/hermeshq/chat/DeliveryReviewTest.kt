package net.sitekings.hermeshq.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import org.junit.Assert.*
import org.junit.Test

class DeliveryReviewTest {
    private val local = ChatMessage("local", ChatMessage.Role.USER, listOf(Part.Text("Repeat")), unconfirmed = true, submissionId = "hq-id1")

    private fun received(fields: String, role: String = "user"): Set<String> {
        val row = Json.parseToJsonElement("""{"role":"$role","content":"Repeat","row_id":55,$fields}""").jsonObject
        return HistoryFold.fold(listOf(row)).flatMapTo(mutableSetOf()) { it.receivedSubmissions }
    }

    @Test fun matchesOnlyTheCorrespondingSendAcrossJoinedRows() {
        for (field in listOf(
            """"input_id":"id1"""", """"submission_id":"hq-id1"""",
            """"display_metadata":{"submission_id":"id1"}""",
            """"display_metadata":{"submission_ids":["other","hq-id1"]}""",
        )) {
            val evidence = received(field)
            assertFalse(local.needsDeliveryReview(evidence))
            assertTrue(local.copy(submissionId = "hq-id2").needsDeliveryReview(evidence))
            assertTrue(local.copy(submissionId = null).needsDeliveryReview(evidence))
        }
    }

    @Test fun identicalTextAndInvisibleRowsDoNotProveDelivery() {
        assertTrue(local.needsDeliveryReview(received(""""input_id":"different"""")))
        val id = """"input_id":"hq-id1""""
        assertTrue(local.needsDeliveryReview(received(id, "assistant")))
        for (flag in listOf(""""archived":true""", """"partial":true""", """"truncated":true""",
            """"display_kind":"hidden"""", """"display_kind":"internal"""", """"row_kind":"compaction"""",
            """"display_metadata":{"model_only":true}""")) {
            assertTrue(flag, local.needsDeliveryReview(received("$id,$flag")))
        }
    }
}
