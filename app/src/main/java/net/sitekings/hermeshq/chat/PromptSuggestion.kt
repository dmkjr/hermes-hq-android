package net.sitekings.hermeshq.chat

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.net.str

/** One runtime's message.start → message.complete → prompt.suggestion sequence. Older gateways omit turn_id. */
internal class PromptSuggestion {
    private var turnId: String? = null
    private var reply: ChatMessage? = null
    private var text: String? = null

    fun clear() {
        turnId = null
        reply = null
        text = null
    }

    fun start(payload: JsonObject) {
        clear()
        turnId = payload.words("turn_id")
    }

    fun complete(payload: JsonObject, messages: List<ChatMessage>) {
        if (turnId == null || reply != null) return
        if (payload.str("status") in setOf("interrupted", "error", "failed", "cancelled") ||
            ("turn_id" in payload && payload.words("turn_id") != turnId)) {
            clear()
            return
        }
        reply = messages.lastOrNull()?.takeIf { it.role == ChatMessage.Role.ASSISTANT && it.error == null }
        if (reply == null) clear()
    }

    fun offer(payload: JsonObject): String? {
        if (reply == null || turnId == null || payload.words("turn_id") != turnId) return null
        val words = payload.words("text")?.trim() ?: return null
        text = words
        return words
    }

    /** A history reload replaces local ids. Stored row identity wins over repeated identical words. */
    fun keepFor(messages: List<ChatMessage>): String? {
        val anchor = reply ?: return null
        val newest = messages.lastOrNull()
        if (newest == null || !anchor.matches(newest)) clear()
        return text
    }

    private fun ChatMessage.matches(other: ChatMessage): Boolean {
        if (role != other.role || other.error != null || other.pending || other.interim) return false
        if (reactionTarget != null && other.reactionTarget != null) return reactionTarget == other.reactionTarget
        return id == other.id || text == other.text
    }

    private fun JsonObject.words(key: String) =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
}
