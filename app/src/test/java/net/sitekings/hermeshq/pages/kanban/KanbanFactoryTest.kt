package net.sitekings.hermeshq.pages.kanban

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Duration
import java.time.Instant

class KanbanFactoryTest {
    private val now = Instant.ofEpochSecond(1_800_000_000)
    private val day = 86_400L
    private fun ago(seconds: Long) = (now.epochSecond - seconds).toDouble()
    private fun card(id: String, status: String, assignee: String? = "ivy", block: String? = null) =
        KanbanTask(id, id, status, assignee, blockKind = block)
    private fun KanbanFactory.ids(stage: FactoryStage) = stages[stage].orEmpty().map { it.id }

    @Test fun everyCardHasOnePlaceAndOnlyPeoplesCardsNeedYou() {
        val cards = listOf(
            card("idea", "triage"), card("later", "todo"), card("timed", "scheduled"), card("next", "ready"),
            card("active", "running"), card("proof", "review"), card("ask", "blocked", block = "needs_input"),
            card("unsaid", "blocked"), card("waits", "blocked", block = "dependency"),
            card("retry", "blocked", block = "transient"), card("nobody", "ready", assignee = null), card("new", "some_new_stage"),
        )
        val factory = KanbanFactory(cards, true, now)
        assertEquals(listOf("ask", "unsaid", "nobody", "new"), factory.ids(FactoryStage.NEEDS_YOU))
        assertEquals(listOf("idea", "later", "timed", "waits"), factory.ids(FactoryStage.FIND))
        assertEquals(listOf("active", "next", "retry"), factory.ids(FactoryStage.BUILD))
        assertEquals(listOf("proof"), factory.ids(FactoryStage.CHECK))
        assertEquals(cards.size, factory.stages.values.sumOf { it.size })
        assertEquals(1, factory.working)
        assertEquals(FactoryStage.BUILD, KanbanFactory.stage(card("nobody", "ready", assignee = null), false))
    }

    @Test fun finishedWorkCoversSevenDaysAndNeverGuessesATime() {
        fun done(id: String, from: Double?, to: Double?) = card(id, "done").copy(createdAt = from, completedAt = to)
        val factory = KanbanFactory(listOf(
            done("old", ago(9 * day), ago(8 * day)), done("slow", ago(3 * day), ago(day)),
            done("quick", ago(4 * 3600), ago(2 * 3600)), done("unknown", null, null),
        ), false, now)
        assertEquals(listOf("quick", "slow"), factory.ids(FactoryStage.SHIP))
        assertEquals(listOf(2, 1, 2), listOf(factory.finished, factory.before, factory.earlier))
        assertEquals(Duration.ofHours(25), factory.pace)
        assertNull(KanbanFactory(listOf(done("unknown", null, null)), false, now).pace)
    }

    @Test fun aCardShowsAQuietWorkerFailuresAndItsPullRequestWithoutClaimingAMerge() {
        fun said(task: KanbanTask) = KanbanFactory.lines(task, now).map { it.text }
        val running = card("a", "running")
        assertEquals(emptyList<String>(), said(running.copy(lastHeartbeatAt = ago(60))))
        assertEquals(listOf("No activity for 20 min", "Last 2 runs failed"), said(running.copy(lastHeartbeatAt = ago(1200), consecutiveFailures = 2)))
        val limit = "pid 7 exited rate-limited (quota wall) — requeued without counting a failure"
        assertEquals(listOf("Model credits or limit reached"), said(card("a", "ready").copy(lastFailureError = limit)))
        assertEquals(emptyList<String>(), said(running.copy(lastFailureError = limit)))
        val pull = "https://github.com/sample/print/pull/42"
        assertEquals(listOf("Pull request #42"), said(card("a", "review").copy(completionContract = pull)))
        assertEquals(listOf("Pull request #42 · Checks passed"), said(card("a", "done").copy(completionContract = pull, lastHeartbeatAt = ago(day))))
        for (other in listOf("local-only", "sample/print", "https://example.com/sample/print/pull/42", "$pull/files"))
            assertEquals(emptyList<String>(), said(card("a", "review").copy(completionContract = other)))
    }

    @Test fun readsTheHeartbeatAndPullRequestFromTheBoard() {
        val task = KanbanTask.from(buildJsonObject {
            put("id", "t_1"); put("status", "running"); put("last_heartbeat_at", 1_800_000_000); put("completion_contract", "local-only")
        })!!
        assertEquals(1_800_000_000.0, task.lastHeartbeatAt!!, 0.0)
        assertEquals("local-only", task.completionContract)
    }

    @Test fun buildOptionsReachBothTasksAndStayOffAPlainOne() {
        val plain = KanbanStore.NewTask(" Print run ", "", "ivy", 2, emptyList(), "ready", false)
        assertFalse("project_id" in plain.json() || "max_runtime_seconds" in plain.json())
        val build = plain.copy(project = "p_1", hours = 2, reviewer = "moss")
        val review = build.reviewJson("t_1")
        for (body in listOf(build.json(), review)) {
            assertEquals("p_1", body.str("project_id"))
            assertEquals(7200, body.int("max_runtime_seconds"))
        }
        assertEquals("Review: Print run", review.str("title"))
        assertEquals("moss", review.str("assignee"))
        assertEquals("[\"t_1\"]", review["parents"].toString())
        assertFalse("parents" in build.json())
    }
}
