package net.sitekings.hermeshq.sessions

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.model.SessionRow
import org.junit.Assert.*
import org.junit.Test

class HQParityTest {
    private val projects = SessionProject.decodeTree(Json.parseToJsonElement("""
        {"projects":[{"id":"first","path":"/first"},{"id":"second","folders":[],"repos":[{"path":"/first"}],"sessionIds":["assigned"]},
                     {"id":"third","folders":["/first"],"session_ids":["member"]}]}
    """))
    private val tree = mapOf("ivy" to projects, "other" to projects)
    private val row = SessionRow.from(Json.parseToJsonElement("""
        {"id":"chat","profile":"ivy","project_id":"second","cwd":"/first"}
    """).jsonObject)!!

    @Test fun assignmentBeatsCwdAndSurvivesMissingTree() {
        assertEquals("", projects[1].root)
        assertTrue(projects[1].paths.isEmpty())
        assertEquals("id:ivy/second", SessionProjects.key(SessionItem.of(row), tree))
        assertEquals("id:ivy/second", SessionProjects.key(row, emptyMap()))
        assertEquals("id:other/second", SessionProjects.key(row.copy(profile = "other"), tree))
        assertEquals("id:ivy/missing", SessionProjects.key(row.copy(projectId = "missing"), tree))
        assertEquals("id:ivy/second", SessionProjects.key(row.copy(id = "member"), tree))
    }

    @Test fun membersAndLegacyPaths() {
        val legacy = row.copy(projectId = null)
        assertEquals("/first", SessionProjects.key(legacy, tree))
        assertEquals("id:ivy/second", SessionProjects.key(legacy.copy(id = "assigned"), tree))
        assertEquals("id:ivy/third", SessionProjects.key(legacy.copy(id = "member"), tree))
        assertEquals("id:other/third", SessionProjects.key(legacy.copy(id = "member", profile = "other"), tree))
        assertEquals("second", SessionProjects.holder("/first", "ivy", tree, "assigned")?.second?.id)
    }

    @Test fun projectActionsDoNotConfuseIdsAndFolders() = kotlinx.coroutines.runBlocking {
        val t = net.sitekings.hermeshq.actions.FakeTransport()
        t.onRest("GET", "/mutation-snapshot", { net.sitekings.hermeshq.actions.RestAnswer(404, "") })
        t.onRest("PATCH", "/chat", { net.sitekings.hermeshq.actions.RestAnswer(200, "{}") })
        val project = projects[1]
        assertNull(project.move(t, row.copy(projectId = null)))
        assertTrue(t.calls.isEmpty())
        assertEquals(Json.parseToJsonElement("""{"project_membership":"second","profile":"ivy"}"""), t.writes("PATCH").single().body)
        assertEquals(Json.parseToJsonElement("""{"project_id":"second"}"""), project.creationFields())
        assertEquals(Json.parseToJsonElement("""{"cwd":"/first","cwd_explicit":true}"""), projects.first().creationFields())
    }

    @Test fun projectFilterKeepsOnlyAssignedRows() {
        val input = SessionListInput(live = listOf(SessionItem.of(row), SessionItem.of(row.copy(id = "other", projectId = null))),
            projectsByProfile = tree, projects = SessionProjects.menuEntries(tree, listOf("ivy")),
            prefs = SessionsViewPrefs(projectFilter = setOf("id:ivy/second")))
        assertEquals(listOf("chat"), SessionListPipeline.groups(input).flatMap { it.sessions }.map { it.id })
    }

    @Test fun failedPollCannotReviveEndedTurn() {
        val cache = WorkingLedger.Cache()
        cache.accept("ledger", 1, setOf("ended", "remote"))
        cache.accept("serve", 1, setOf("ended"))
        cache.finish(setOf("ended"), 3)
        cache.accept("ledger", 2, setOf("ended", "remote"))
        // Ledger fails during the next poll. Only serve gets a new answer.
        cache.accept("serve", 70000, emptySet())
        assertEquals(setOf("remote"), cache.active)
        cache.accept("ledger", 70001, setOf("ended"))
        assertEquals(setOf("ended"), cache.active)
    }
}
