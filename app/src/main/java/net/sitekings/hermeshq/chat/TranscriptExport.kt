package net.sitekings.hermeshq.chat

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.asObj

/** Only the document picker sees the local filename. Hermes performs the redaction. */
data class TranscriptFile(val name: String, val mime: String, val content: String)

internal data class TranscriptExportRequest(val format: String, val filename: String?, val redact: Boolean) {
    val allowsLegacySave get() = !redact && format == "json" && filename == null

    companion object {
        const val USAGE = "Usage: /save [md|html|json] [filename] [redact]"
        const val LEGACY_REFUSED = "Update your gateway to export this format, filename or redacted transcript. Nothing was saved."

        fun parse(argument: String): TranscriptExportRequest? {
            var format: String? = null
            var filename: String? = null
            var redact = false
            for (word in argument.split(Regex("[\\s\\p{Z}]+")).filter { it.isNotEmpty() }) {
                when (val token = word.lowercase()) {
                    "redact", "--redact" -> redact = true
                    "json", "snapshot", "md", "markdown", "html" -> {
                        if (format != null) return null
                        format = when (token) {
                            "snapshot" -> "json"
                            "markdown" -> "md"
                            else -> token
                        }
                    }
                    else -> {
                        if (filename != null || token.startsWith("--")) return null
                        filename = word
                    }
                }
            }
            return TranscriptExportRequest(format ?: "json", filename, redact)
        }
    }

    fun outputFilename(serverFilename: String?, sessionId: String): String {
        val leaf = (filename ?: serverFilename.orEmpty()).replace('\\', '/').trimEnd('/').substringAfterLast('/')
        val safe = leaf.filterNot { it.isISOControl() || it.category == CharCategory.FORMAT || it in ":*?\"<>|" }
            .trim { it == '.' || it.isWhitespace() }
        val name = safe.ifEmpty {
            val id = sessionId.filter { it.isLetterOrDigit() || it in "-_" }.ifEmpty { "session" }
            "hermes_session_$id.$format"
        }
        // Stay within Android filesystem component limits, preserving whole code points and short extensions.
        if (name.toByteArray().size <= 240) return name
        val extension = name.substringAfterLast('.', "")
        val suffix = if (extension.toByteArray().size in 1..16) ".$extension" else ""
        val stem = name.removeSuffix(suffix)
        val budget = 240 - suffix.toByteArray().size
        var end = minOf(budget, stem.length)
        while (end > 0 && (stem[end - 1].isHighSurrogate() || stem.substring(0, end).toByteArray().size > budget)) end--
        return stem.take(end) + suffix
    }
}

internal suspend fun exportTranscript(
    argument: String,
    sessionId: () -> String,
    call: suspend (String, Long, JsonObjectBuilder.() -> Unit) -> JsonElement,
    present: (TranscriptFile) -> Boolean,
): String {
    val request = TranscriptExportRequest.parse(argument) ?: return TranscriptExportRequest.USAGE
    val response = try {
        call("session.export", 60_000) {
            put("format", request.format)
            put("redact", request.redact)
        }.asObj()
    } catch (e: GatewayError) {
        if (e.code != "rpc--32601") throw e
        // A host-side save cannot honor a redaction, custom filename or alternate format.
        if (!request.allowsLegacySave) return TranscriptExportRequest.LEGACY_REFUSED
        return SlashResults.render(call("session.save", 30_000) {}).ifEmpty { "The gateway returned no saved file." }
    }
    val content = (response?.get("content") as? JsonPrimitive)?.takeIf { it.isString }?.content
        ?: return "The gateway returned no transcript export. Nothing was saved."
    val serverName = (response?.get("filename") as? JsonPrimitive)?.takeIf { it.isString }?.content
    val name = request.outputFilename(serverName, sessionId())
    val mime = when (request.format) {
        "html" -> "text/html"
        "md" -> "text/markdown"
        else -> "application/json"
    }
    return if (present(TranscriptFile(name, mime, content))) "Transcript ready to save: $name"
    else "Finish the current command before exporting."
}
