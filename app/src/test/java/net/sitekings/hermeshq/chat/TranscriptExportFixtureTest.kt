package net.sitekings.hermeshq.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import net.sitekings.hermeshq.demo.DemoGateway
import net.sitekings.hermeshq.demo.DemoState
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files
import java.util.concurrent.Executors

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TranscriptExportFixtureTest {
    @Test fun typedSaveOpensTheDocumentRequestWithOnlyTheRedactedDemoTranscript() = runBlocking {
        val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + thread)
        val http = GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {})
        val conn = GatewayConnection(http, scope, defaultProfile = { "default" })
        val cache = Files.createTempDirectory("export-demo").toFile()
        val chat = ChatSession(DemoState.ATLAS_CHAT, "default", "Atlas", conn, TranscriptCache(cache), scope)
        try {
            conn.start()
            assertTrue(conn.awaitReady(10_000))
            withContext(thread) { chat.open() }
            withTimeout(10_000) { chat.state.first { !it.loading && chat.runtimeId != null } }
            withContext(thread) { chat.send("/save --redact markdown ../notes.md") }
            val state = withTimeout(10_000) { chat.state.first { it.screenAsk is ChatSession.ScreenAsk.Export } }
            val file = (state.screenAsk as ChatSession.ScreenAsk.Export).file
            assertEquals("notes.md", file.name)
            assertEquals("text/markdown", file.mime)
            assertTrue(file.content.contains("[REDACTED]"))
            assertFalse(file.content.contains("backup fail"))
            withContext(thread) { chat.consumeScreenAsk() }
            assertEquals(null, chat.state.value.screenAsk)
        } finally {
            withContext(thread) { chat.close() }
            conn.stop()
            scope.cancel()
            thread.close()
            cache.deleteRecursively()
        }
    }
}
