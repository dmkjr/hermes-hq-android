package net.sitekings.hermeshq.pages.jobs

import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.notify.InboxBaseline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** Synthetic equivalents of v2/tests/jobs-workspace.spec.ts. */
class InboxParityTest {
    private fun page(rows: String) = InboxPage.read(HermesJson.parseToJsonElement("""{"items":[$rows]}"""), "example")

    @Test fun filtersPrivateAndUnownedRowsBeforeCountingUnread() {
        val p = page("""
            {"session_id":"a","job_id":"daily","delivered_at":1,"preview":"<think>Private</think>Ready.","unread":true},
            {"session_id":"a","job_id":"daily","delivered_at":1,"running":true,"unread":true},
            {"session_id":"b","job_id":"daily","delivered_at":2,"preview":"Private","display_kind":"failed_turn","unread":true},
            {"session_id":"c","delivered_at":1,"preview":"[SILENT]","unread":true},
            {"session_id":"d","delivered_at":1,"model_only":true,"preview":"Private","unread":true},
            {"session_id":"e","delivered_at":1,"profile":"other","unread":true},
            {"session_id":"f","delivered_at":1,"profile_name":"other","unread":true},
            {"session_id":" g","delivered_at":1,"unread":true},
            {"session_id":"h","delivered_at":1,"preview":"<think>Private","unread":true},
            {"session_id":"i","delivered_at":1,"job_id":"one","unread":true},
            {"session_id":"i","delivered_at":2,"job_id":"two","unread":true}
        """)
        assertEquals(listOf("a", "b"), p.items.map { it.sessionId })
        assertEquals(listOf("Ready.", "This job could not deliver a result."), p.items.map { it.preview })
        assertEquals(2, p.unreadCount)
        assertEquals(setOf("example"), p.items.map { it.profile }.toSet())
    }

    @Test fun onlyMatchingReceiptConfirmsTheReviewedRun() {
        fun mark(answer: String) = InboxPage.receipt(HermesJson.parseToJsonElement(answer), "run", true, "example")
        assertEquals(false, mark("""{"session_id":"run","unread":false}"""))
        for (invalid in listOf("""{"session_id":"other","unread":false}""", """{"session_id":"run","profile":"other","unread":false}""",
            """{"session_id":"run","unread":true}""", """{"session_id":"run"}""")) {
            assertThrows(IllegalStateException::class.java) { mark(invalid) }
        }
    }

    @Test fun firstBackgroundPollIsSilentAndCompletedDeliveriesAreScoped() {
        val tracker = InboxBaseline()
        val first = page("""{"session_id":"a","delivered_at":1,"unread":true}""").items.single()
        val second = first.copy(sessionId = "b")
        assertEquals(emptyList<InboxItem>(), tracker.observe("example", listOf(first, second.copy(running = true))))
        assertEquals(emptyList<InboxItem>(), tracker.observe("other", listOf(second)))
        assertEquals(listOf(second), tracker.observe("example", listOf(first, second)))
        assertEquals(emptyList<InboxItem>(), tracker.observe("example", listOf(first, second)))
        tracker.clear()
        assertEquals(emptyList<InboxItem>(), tracker.observe("example", listOf(second)))
    }
}
