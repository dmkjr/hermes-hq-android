package net.sitekings.hermeshq.chat

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptExportTest {
    @Test fun argumentsAndAliases() {
        assertEquals(SlashCatalog.Surface.Action("save"), SlashCatalog.resolve("/save", null)?.surface)
        for (arg in listOf("md notes.md redact", "redact notes.md markdown", "notes.md --redact MD")) {
            assertEquals(TranscriptExportRequest("md", "notes.md", true), TranscriptExportRequest.parse(arg))
        }
        assertEquals(TranscriptExportRequest("json", null, false), TranscriptExportRequest.parse(""))
        assertEquals(TranscriptExportRequest.parse(""), TranscriptExportRequest.parse("snapshot"))
        for (arg in listOf("md html", "json snapshot", "md a.md b.md redact", "--unknown")) {
            assertNull(TranscriptExportRequest.parse(arg))
        }
    }

    @Test fun safeNamesIncludeExtensionEvenWithMultibyteText() {
        val request = TranscriptExportRequest.parse("html")!!
        assertEquals("hermes_session_demochat.html", request.outputFilename(null, "demo/../chat"))
        assertEquals("demo.html", request.outputFilename("../../demo.html", "demo"))
        assertEquals("hermes_session_demo.html", request.outputFilename("..", "demo"))
        assertEquals("badname.html", request.outputFilename(".bad\u0000:name.html", "demo"))
        for (path in listOf("../../notes.md", "folder\\notes.md")) {
            assertEquals("notes.md", TranscriptExportRequest.parse("md $path")!!.outputFilename("ignored.md", "demo"))
        }
        val long = request.outputFilename("文🙂".repeat(200) + ".html", "demo")
        assertTrue(long.toByteArray().size <= 240)
        assertTrue(long.endsWith(".html"))
        assertEquals(long, long.toByteArray().toString(Charsets.UTF_8))
    }

    @Test fun gatewayGetsOnlyFormatAndRedactAndOnlyContentReachesTheFile() = runBlocking {
        for ((format, mime) in mapOf("md" to "text/markdown", "json" to "application/json", "html" to "text/html")) {
            var file: TranscriptFile? = null
            val result = exportTranscript("redact notes.$format $format", { "demo" }, { method, timeout, params ->
                assertEquals("session.export", method)
                assertEquals(60_000L, timeout)
                assertEquals(buildJsonObject { put("format", format); put("redact", true) }, buildJsonObject(params))
                buildJsonObject { put("filename", "server.json"); put("content", "Demo — [REDACTED]") }
            }) { file = it; true }
            assertEquals(TranscriptFile("notes.$format", mime, "Demo — [REDACTED]"), file)
            assertTrue(result.contains("ready to save"))
        }
    }

    @Test fun unsupportedExportOnlyFallsBackForUnnamedPlainJson() = runBlocking {
        for (arg in listOf("", "snapshot", "redact", "json --redact", "md", "html", "json notes.json", "notes.json")) {
            val methods = mutableListOf<String>()
            val result = exportTranscript(arg, { "demo" }, { method, _, params ->
                methods += method
                if (method == "session.export") throw GatewayError("rpc--32601")
                assertTrue(buildJsonObject(params).isEmpty())
                buildJsonObject { put("file", "/fixture/demo.json") }
            }) { error("No document expected") }
            if (arg in listOf("", "snapshot")) {
                assertEquals(listOf("session.export", "session.save"), methods)
                assertEquals("Saved transcript to /fixture/demo.json", result)
            } else {
                assertEquals(listOf("session.export"), methods)
                assertEquals(TranscriptExportRequest.LEGACY_REFUSED, result)
            }
        }
    }

    @Test fun malformedOrRefusedExportsNeverFallBack() = runBlocking {
        for (response in listOf(JsonObject(emptyMap()), buildJsonObject { put("content", 123) })) {
            val result = exportTranscript("", { "demo" }, { method, _, params ->
                assertEquals("session.export", method)
                assertEquals(buildJsonObject { put("format", "json"); put("redact", false) }, buildJsonObject(params))
                response
            }) { error("Invalid export") }
            assertTrue(result.contains("Nothing was saved"))
        }
        var attempted = false
        val result = exportTranscript("md html", { "demo" }, { _, _, _ ->
            attempted = true
            JsonPrimitive(false)
        }) { error("Invalid arguments") }
        assertFalse(attempted)
        assertEquals(TranscriptExportRequest.USAGE, result)
        val error = runCatching {
            exportTranscript("", { "demo" }, { method, _, _ ->
                assertEquals("session.export", method)
                throw GatewayError("rpc-4030")
            }) { error("Refused export") }
        }.exceptionOrNull()
        assertEquals("rpc-4030", (error as? GatewayError)?.code)
    }
}
