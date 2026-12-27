package net.sitekings.hermeshq.chat

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.actions.FakeTransport
import net.sitekings.hermeshq.actions.RestAnswer
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.RpcTransportException
import net.sitekings.hermeshq.net.str
import org.junit.Assert.*
import org.junit.Test

class ChatCommandParityTest {
    @Test fun replayUsesOriginalOwnerFenceAndRawFocus() = runBlocking {
        val t = FakeTransport()
        t.onCall("session.resume", { Json.parseToJsonElement("""{"session_id":"root","revision":4,"execution_generation":2}""") },
            { Json.parseToJsonElement("""{"session_id":"root","revision":5,"execution_generation":3}""") })
        t.onCall("session.mutate", { throw RpcTransportException("timeout") }, { Json.parseToJsonElement("{}") })
        val mutation = ChatMutation()
        suspend fun send() = mutation.compress(t, "leaf", "ivy", "here 2 --preview")
        assertTrue(runCatching { send() }.exceptionOrNull() is RpcTransportException)
        send()
        val calls = t.calls.filter { it.method == "session.mutate" }
        assertEquals(2, calls.size)
        val p = calls.first().params
        assertEquals(p, calls.last().params)
        assertEquals("root", p.str("session_id"))
        assertEquals("ivy", p.str("profile"))
        assertEquals("4", p["expected_revision"].toString())
        assertEquals("2", p["expected_generation"].toString())
        assertEquals("here 2 --preview", p["payload"]!!.jsonObject.str("focus"))
    }

    @Test fun missingSnapshotNeverFallsBackToAnUnfencedWrite() = runBlocking {
        val t = FakeTransport()
        t.onCall("session.resume", { Json.parseToJsonElement("{}") })
        t.onRest("GET", "/mutation-snapshot", { RestAnswer(404, "") })
        assertTrue(runCatching { ChatMutation().compress(t, "leaf", "ivy", "") }.exceptionOrNull() is GatewayError)
        assertEquals(listOf("session.resume"), t.calls.map { it.method })
    }

    @Test fun queueControlsStayLocal() {
        for (name in listOf("/q", "/queue")) assertEquals(SlashCatalog.Surface.Action("queue"), SlashCatalog.resolve(name, null)?.surface)
        for (arg in listOf("", "list", "clear", "rm 1", "move 2 1", "edit 2 revised")) assertTrue(SlashCatalog.queueControl(arg))
        for (arg in listOf("list the files", "clear the table", "edit my notes", "move this")) assertFalse(SlashCatalog.queueControl(arg))
    }

    @Test fun branchRetriesOnlyAConfirmedConflictAndUsesChildReceipt() = runBlocking {
        val t = FakeTransport()
        t.onCall("session.resume", { Json.parseToJsonElement("""{"session_id":"root","revision":4,"execution_generation":2}""") })
        t.onCall("session.mutate", { throw net.sitekings.hermeshq.net.RpcException(409, "revision_conflict",
            Json.parseToJsonElement("""{"revision":6,"execution_generation":3}""")) },
            { Json.parseToJsonElement("""{"session_id":"root","branched_session_id":"child"}""") })
        assertEquals("child", ChatMutation().branch(t, "leaf", "ivy", 42, " Next "))
        val calls = t.calls.filter { it.method == "session.mutate" }.map { it.params }
        assertEquals(2, calls.size)
        assertNotEquals(calls.first()["request_id"], calls.last()["request_id"])
        assertEquals("6", calls.last()["expected_revision"].toString())
        assertEquals("3", calls.last()["expected_generation"].toString())
        assertEquals("branch", calls.last().str("operation"))
        assertEquals(Json.parseToJsonElement("""{"title":"Next","through_message_id":42}"""), calls.last()["payload"])
    }

    @Test fun renameOnlyNeedsRevisionAndBranchCannotOpenParent() = runBlocking {
        val t = FakeTransport()
        t.onCall("session.resume", { Json.parseToJsonElement("""{"session_id":"root","revision":4}""") },
            { Json.parseToJsonElement("""{"session_id":"root","revision":5,"execution_generation":3}""") })
        t.onCall("session.mutate", { Json.parseToJsonElement("""{"session_id":"root"}""") })
        val mutations = ChatMutation()
        mutations.rename(t, "leaf", "ivy", "Report")
        val p = t.calls.last().params
        assertEquals("rename", p.str("operation"))
        assertEquals("Report", p["payload"]!!.jsonObject.str("title"))
        assertFalse("expected_generation" in p)
        assertTrue(runCatching { mutations.branch(t, "leaf", "ivy", null, null) }.exceptionOrNull() is GatewayError)
    }

    @Test fun navigationAliasesAreAvailable() {
        for (name in listOf("/resume", "/sessions", "/switch", "/fork", "/branch")) {
            assertFalse(name.drop(1) in SlashCatalog.nativeUnsupported)
            assertEquals(if (name == "/fork" || name == "/branch") SlashCatalog.Surface.Action("branch")
                else SlashCatalog.Surface.Picker("session"), SlashCatalog.resolve(name, null)?.surface)
        }
    }
}
