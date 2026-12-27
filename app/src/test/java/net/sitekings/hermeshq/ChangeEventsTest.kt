package net.sitekings.hermeshq

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.demo.DemoGateway
import net.sitekings.hermeshq.more.TasksApi
import net.sitekings.hermeshq.more.TasksStore
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.sessions.projectsAffected
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** `projects.changed` and `tasks.changed` read the lists again (iOS SessionStore / TasksStore). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChangeEventsTest {
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.Default)
    @After fun tearDown() = scope.cancel()
    private fun obj(s: String) = HermesJson.parseToJsonElement(s) as JsonObject

    @Test fun projectsChangedNamesItsBots() {
        assertNull(projectsAffected(obj("{}")))                                  // a legacy `{}`: every bot
        assertNull(projectsAffected(obj("""{"profiles":["atlas"],"full_refresh":true}""")))
        assertEquals(setOf("atlas", "nova"), projectsAffected(obj("""{"profiles":[" atlas ",""],"profile_seqs":{"nova":4},"broadcast_id":"b1"}""")))
    }

    @Test fun taskChangesReadTheSharedListAcrossClients() = runBlocking {
        val gateway = DemoGateway()
        fun client() = TasksApi(GatewayHttp(DemoGateway.account(), {}, {}, gateway))
        val store = TasksStore(client(), scope)
        val other = client()
        suspend fun changed(type: String) {
            store.onGatewayEvent(type)
            store.onGatewayEvent(type)
            // One read per burst, including when both clients send multiple notifications.
            withTimeout(10_000) { job.children.single().join() }
        }

        store.onGatewayEvent("projects.changed")
        store.onGatewayEvent("plugin.other.tasks.changed")
        assertTrue(job.children.none())

        store.reload()
        assertTrue(store.state.value.loaded)
        val made = other.create(TasksStore.newTaskFields("Shared checklist", "", null, null))
        assertTrue(store.state.value.tasks.none { it.id == made.id })
        changed("plugin.hermes-hq-push.tasks.changed")
        assertTrue(store.state.value.tasks.any { it.id == made.id })

        other.delete(made.id)
        changed("tasks.changed")
        assertTrue(store.state.value.tasks.none { it.id == made.id })

        val offline = other.create(TasksStore.newTaskFields("Added while disconnected", "", null, null))
        changed("gateway.ready")
        assertTrue(store.state.value.tasks.any { it.id == offline.id })
    }
}
