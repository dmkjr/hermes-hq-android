package net.sitekings.hermeshq.chat

import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.net.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PromptSuggestionTest {
    private fun payload(raw: String) = HermesJson.parseToJsonElement(raw) as JsonObject
    private val start = payload("""{"turn_id":"a"}""")
    private val done = payload("{}")
    private val hint = payload("""{"turn_id":"a","text":"  Try the next sample  "}""")
    private val reply = ChatMessage("reply", ChatMessage.Role.ASSISTANT, listOf(Part.Text("Done")), rowId = 8)
    private val track = PromptSuggestion()

    @Test fun needsANamedCompletedTurnAndText() {
        track.start(done)
        track.complete(done, listOf(reply))
        assertNull(track.offer(hint))
        track.start(start)
        assertNull(track.offer(hint))
        track.complete(done, listOf(reply))
        assertNull(track.offer(payload("""{"turn_id":"b","text":"A different turn"}""")))
        assertNull(track.offer(payload("""{"turn_id":"a","text":123}""")))
        assertNull(track.offer(payload("""{"turn_id":"a","text":"  "}""")))
        assertEquals("Try the next sample", track.offer(hint))
    }

    @Test fun newerStartRejectsAReplayedFrameAndClearsThePriorOffer() {
        track.start(start)
        track.complete(done, listOf(reply))
        track.offer(hint)
        track.start(payload("""{"turn_id":"b"}"""))
        assertNull(track.keepFor(listOf(reply)))
        track.complete(done, listOf(reply))
        assertNull(track.offer(hint))
        assertEquals("Take two", track.offer(payload("""{"turn_id":"b","text":"Take two"}""")))
    }

    @Test fun survivesReloadButNotAnotherDeviceRepeatingTheSameReply() {
        track.start(start)
        track.complete(done, listOf(reply))
        track.offer(hint)
        val stored = reply.copy(id = "stored")
        assertEquals("Try the next sample", track.keepFor(listOf(stored)))
        assertNull(track.keepFor(listOf(stored, stored.copy(id = "another", rowId = 10))))
        assertNull(track.offer(hint))
    }

    @Test fun noHintAfterARewindOrDismissalOrAnInterruptedTurn() {
        track.start(start)
        track.complete(done, listOf(reply))
        assertNull(track.keepFor(emptyList()))
        assertNull(track.offer(hint))
        track.start(start)
        track.complete(payload("""{"status":"interrupted"}"""), listOf(reply))
        assertNull(track.offer(hint))
        track.start(start)
        track.complete(done, listOf(reply))
        track.offer(hint)
        track.clear()
        assertNull(track.offer(hint))
    }

    @Test fun pendingWorkAndHeldOrQueuedSendsHideTheOffer() {
        val idle = ChatSession.UiState(loading = false, suggestion = "What next?")
        assertEquals("What next?", idle.offeredSuggestion)
        assertNull(idle.copy(busy = true).offeredSuggestion)
        assertNull(idle.copy(queued = listOf("Queued")).offeredSuggestion)
        assertNull(idle.copy(serverQueueHeld = true).offeredSuggestion)
        assertNull(idle.copy(screenAsk = ChatSession.ScreenAsk.Commands).offeredSuggestion)
        assertNull(idle.copy(draftReturn = "Pending draft").offeredSuggestion)
    }
}
