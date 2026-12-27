package net.sitekings.hermeshq.chat

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.actions.SessionTransport
import net.sitekings.hermeshq.actions.SessionWrite
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str
import java.util.UUID

/** Per-chat authority compression. An unknown outcome keeps the same receipt for an explicit retry. */
internal class CompressMutation {
    private data class Key(val account: String, val profile: String, val owner: String, val argument: String)
    private val pending = mutableMapOf<Key, SessionWrite.Identity>()
    private var sending = false

    suspend fun send(t: SessionTransport, id: String, profile: String, argument: String): JsonElement {
        if (sending) throw GatewayError("busy", "Compression is already running.")
        sending = true
        try {
            val resumed = t.call("session.resume", buildJsonObject {
                put("session_id", id); put("profile", profile); put("omit_messages", true)
            }, 20_000).asObj()
            val owner = resumed?.str("session_id")?.takeIf { it.isNotBlank() } ?: id
            val key = Key(t.accountKey, profile, owner, argument)
            val identity = pending[key] ?: run {
                val revision = SessionWrite.whole(resumed?.get("revision"))
                val generation = SessionWrite.whole(resumed?.get("execution_generation"))
                val snapshot = if (revision == null || generation == null)
                    (SessionWrite.snapshot(t, owner, profile) as? SessionWrite.Snapshot.Fenced)?.identity else null
                fun missing(): Nothing = throw GatewayError("unavailable", "This chat isn’t ready to compress yet.")
                SessionWrite.Identity(UUID.randomUUID().toString(), revision ?: snapshot?.revision ?: missing(),
                    generation ?: snapshot?.generation ?: missing()).also { pending[key] = it }
            }
            val params = buildJsonObject {
                put("session_id", owner); put("profile", profile); put("operation", "compress")
                put("request_id", identity.requestId); put("expected_revision", identity.revision)
                put("expected_generation", requireNotNull(identity.generation))
                put("payload", buildJsonObject { if (argument.isNotEmpty()) put("focus", argument) })
            }
            try {
                return t.call("session.mutate", params, 300_000).also { pending.remove(key) }
            } catch (e: RpcException) {
                pending.remove(key)
                throw e
            }
        } finally {
            sending = false
        }
    }
}
