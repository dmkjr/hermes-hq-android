package net.sitekings.hermeshq.chat

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.actions.SessionTransport
import net.sitekings.hermeshq.actions.SessionWrite
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Per-chat authority edits. Keep receipts across transport failures so an explicit retry is idempotent. */
internal class ChatMutation {
    private data class Key(val account: String, val profile: String, val owner: String, val operation: String, val payload: JsonObject)
    private val pending = mutableMapOf<Key, SessionWrite.Identity>()
    private val sending = AtomicBoolean()

    suspend fun compress(t: SessionTransport, id: String, profile: String, argument: String) =
        send(t, id, profile, "compress", buildJsonObject { if (argument.isNotEmpty()) put("focus", argument) }, 300_000)

    suspend fun rename(t: SessionTransport, id: String, profile: String, title: String) =
        send(t, id, profile, "rename", buildJsonObject { put("title", title) }, 30_000)

    suspend fun branch(t: SessionTransport, id: String, profile: String, boundary: Long?, title: String?): String {
        val result = send(t, id, profile, "branch", buildJsonObject {
            boundary?.let { require(it > 0); put("through_message_id", it) }
            title?.trim()?.takeIf { it.isNotEmpty() }?.let { put("title", it) }
        }, 60_000)
        // session_id identifies the parent. Never navigate to it as if a child was created.
        return result.asObj()?.str("branched_session_id")?.takeIf { it.isNotBlank() && it != id }
            ?: throw GatewayError("shape", "Hermes did not return the new chat.")
    }

    private suspend fun send(t: SessionTransport, id: String, profile: String, operation: String,
                             payload: JsonObject, timeout: Long): JsonElement {
        if (!sending.compareAndSet(false, true)) throw GatewayError("busy", "Another chat edit is in progress.")
        try {
            val resumed = t.call("session.resume", buildJsonObject {
                put("session_id", id); put("profile", profile); put("omit_messages", true)
            }, 20_000).asObj()
            val owner = resumed?.str("session_id")?.takeIf { it.isNotBlank() } ?: id
            val key = Key(t.accountKey, profile, owner, operation, payload)
            if (operation == "rename") pending.keys.removeAll { it.operation == "rename" && it != key }
            suspend fun identity(source: JsonObject?, previous: SessionWrite.Identity? = null): SessionWrite.Identity {
                val revision = SessionWrite.whole(source?.get("revision"))
                val generation = SessionWrite.whole(source?.get("execution_generation")) ?: previous?.generation?.takeIf { revision != null }
                val snapshot = if (revision == null || (operation != "rename" && generation == null))
                    (SessionWrite.snapshot(t, owner, profile) as? SessionWrite.Snapshot.Fenced)?.identity else null
                fun missing(): Nothing = throw GatewayError("unavailable", "This chat isn’t ready to $operation yet.")
                return SessionWrite.Identity(UUID.randomUUID().toString(), revision ?: snapshot?.revision ?: missing(),
                    if (operation == "rename") null else generation ?: snapshot?.generation ?: missing())
            }
            var receipt = pending[key] ?: identity(resumed)
            var retried = false
            while (true) {
                pending[key] = receipt
                val params = buildJsonObject {
                    put("session_id", owner); put("profile", profile); put("operation", operation)
                    put("request_id", receipt.requestId); put("expected_revision", receipt.revision)
                    receipt.generation?.let { put("expected_generation", it) }
                    put("payload", payload)
                }
                try {
                    return t.call("session.mutate", params, timeout).also { result ->
                        if (operation == "branch" && result.asObj()?.str("branched_session_id") in listOf(null, "", id, owner))
                            throw GatewayError("shape", "Hermes did not return the new chat.")
                        pending.remove(key)
                    }
                } catch (e: RpcException) {
                    pending.remove(key)
                    val data = e.data.asObj()
                    val reason = data?.str("reason") ?: e.message
                    if (operation != "branch" || retried || reason !in setOf("revision_conflict", "stale_generation")) throw e
                    retried = true
                    receipt = identity(data, receipt)
                }
            }
        } finally {
            sending.set(false)
        }
    }
}
