package net.sitekings.hermeshq

import androidx.test.core.app.ApplicationProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.BotMeta
import net.sitekings.hermeshq.model.SessionPreview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A bot's dot, once read, stays gone until its chat moves on (owner, 2026-12-12: "Read is not sticking"). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UnreadStoreTest {
    private fun bot(active: Double) = Bot("demo", false, "Demo", null, null, null, false,
        SessionPreview("s1", null, "Bot Chat", "hi", 1.0, active, 3), BotMeta(), null)

    private fun history(
        incoming: String = "[Cron delivery: Daily notes] Finished.",
        answer: String = "Filed.",
        profile: String = "demo",
        time: Int = 5,
    ) = Json.parseToJsonElement("""
        {"profile":"$profile","session_id":"s1","messages":[
          {"timestamp":3,"role":"assistant","content":"An earlier answer."},
          {"timestamp":4,"role":"user","content":"$incoming"},
          {"timestamp":$time,"role":"assistant","content":"$answer"}
        ]}
    """).jsonObject

    @Test fun onlyConfirmedNonQuestionReportsAreQuiet() {
        val check = ReportCheck("demo", "s1", 3000, 5000, 3)
        assertTrue(check.quiet(history()))
        assertTrue(check.quiet(history("Message from agent 'oak': done", "[SILENT]")))
        assertFalse(check.quiet(history("Thanks")))
        assertFalse(check.quiet(history("[Cron delivery: Daily notes] Ready?")))
        assertFalse(check.quiet(history(answer = "Send it？")))
        assertFalse(check.quiet(history(profile = "other")))
        assertFalse(check.quiet(history(time = 4)))
        assertFalse(check.quiet(history(time = 0)))
        assertFalse(ReportCheck("demo", "s2", 3000, 5000, 3).quiet(history()))
        assertFalse(ReportCheck("demo", "s1", 2000, 5000, 45).quiet(history()))
    }

    @Test fun quietReportCannotClearManualMarksOtherAccountsOrNewerActivity() {
        val store = UnreadStore(ApplicationProvider.getApplicationContext())
        val a = "https://alpha.example.com"
        val b = "https://beta.example.com"
        fun advance(account: String): ReportCheck {
            store.update(account, listOf(bot(3.0)), null)
            store.update(account, listOf(bot(5.0)), null)
            return checkNotNull(store.reportCheck(account, "demo"))
        }
        val first = advance(a)
        val other = advance(b)
        assertFalse(store.settle(b, first, history()))
        store.markUnread(a, bot(5.0))
        assertFalse(store.settle(a, first, history()))
        assertTrue(store.settle(b, other, history()))
        assertEquals(emptySet<String>(), store.unreadSet(b))
        assertEquals(setOf("demo"), store.unreadSet(a))
        store.update(a, listOf(bot(6.0)), null)
        assertEquals(null, store.reportCheck(a, "demo"))
        store.update(b, listOf(bot(7.0)), null)
        val stale = checkNotNull(store.reportCheck(b, "demo"))
        store.update(b, listOf(bot(8.0)), null)
        assertFalse(store.settle(b, stale, history(time = 7)))
        assertEquals(setOf("demo"), store.unreadSet(b))
    }

    @Test fun readSticksUntilNewActivity() {
        val store = UnreadStore(ApplicationProvider.getApplicationContext())
        val acct = "https://gw.example.com"
        store.update(acct, listOf(bot(1_000.0)), null)                       // first sight: baseline only
        assertEquals(setOf("demo"), store.update(acct, listOf(bot(2_000.0)), null))
        store.markRead(acct, bot(1_000.0), 2_000_000L)                       // read from a stale roster row
        assertEquals(emptySet<String>(), store.update(acct, listOf(bot(2_000.0)), null))
        assertEquals(setOf("demo"), store.update(acct, listOf(bot(3_000.0)), null))
    }
}
