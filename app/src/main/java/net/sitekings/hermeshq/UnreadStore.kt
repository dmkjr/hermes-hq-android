package net.sitekings.hermeshq

import android.content.Context
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.double
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.sessions.SessionLatestRules

internal class ReportCheck(val profile: String, val session: String, val read: Long, val updated: Long, val count: Long?) {
    private fun matches(source: JsonObject) =
        source.str("session_id")?.let { it == session } != false &&
            listOf("profile", "profile_name").all { source.str(it)?.let { name -> name == profile } != false }

    /** Only a dated tail covering the last read through this exact update can clear a new activity dot. */
    fun quiet(body: JsonObject): Boolean {
        if (!matches(body) || body.bool("ok") == false || body.str("error") != null) return false
        val rows = body.arr("messages") ?: return false
        var incoming = false
        var sawReport = false
        var oldest = Long.MAX_VALUE
        var newest = 0L
        for (item in rows) {
            val row = item.asObj() ?: return false
            if (!matches(row)) return false
            val at = row.double("timestamp") ?: row.double("created_at") ?: return false
            if (!at.isFinite() || at <= 0) return false
            val ms = (if (at >= 1e12) at else at * 1000).toLong()
            if (ms < newest) return false
            oldest = minOf(oldest, ms)
            newest = maxOf(newest, ms)
            val words = SessionLatestRules.words(row["content"]).trim()
            val report = delivery.containsMatchIn(words) || (row.str("source") ?: row.str("origin")) in setOf("cron", "bot_delivery", "delegate", "subagent") ||
                row.bool("is_delivery") == true
            if (row.str("role") == "user") incoming = report
            if (ms <= read) continue
            val display = row.str("display_content").orEmpty()
            if (words.isEmpty() || '?' in words || '？' in words || '?' in display || '？' in display ||
                listOf("partial", "streaming", "pending", "redacted", "interrupted").any { row.bool(it) == true }) return false
            when (row.str("role")) {
                "user" -> if (!incoming) return false
                "assistant" -> if (!incoming && !report) return false
                else -> return false
            }
            sawReport = true
        }
        return sawReport && newest >= updated && (oldest <= read || rows.size < LIMIT && rows.size.toLong() == count)
    }

    companion object {
        const val LIMIT = 30
        private val delivery = Regex("""(?i)^\[?(?:message from (?:agent '|🤖)|cron delivery:|cronjob (?:response:|"))""")
    }
}

/**
 * Device-local bot unread dots (spec 02 §4): a baseline of each Bot Chat's last activity; a newer activity
 * marks it unread. The first sight of a bot only records its baseline, so a fresh install shows no dots.
 */
class UnreadStore(context: Context) {
    private val prefs = context.getSharedPreferences("unread", Context.MODE_PRIVATE)
    private val checks = mutableMapOf<String, ReportCheck>()

    private fun k(account: String, profile: String) = "${net.sitekings.hermeshq.gateways.AccountScope.id(account)}|$profile"

    @Synchronized
    fun update(account: String, bots: List<Bot>, openChatKey: String?): Set<String> {
        val e = prefs.edit()
        val out = HashSet<String>()
        for (b in bots) {
            val c = b.canonical ?: continue
            val stamp = c.lastActive ?: continue
            val key = k(account, b.profile)
            val baseline = prefs.getLong("b|$key", -1L)
            val stampMs = (stamp * 1000).toLong()
            val open = openChatKey == "${b.profile}/${c.openId}"
            val wasUnread = prefs.getBoolean("u|$key", false)
            val sameChat = prefs.getString("s|$key", null) == c.openId
            if (open || stampMs > baseline || !sameChat) {
                checks.remove(key)
                if (!open && !wasUnread && baseline > 0 && stampMs > baseline && !b.meta.hidden &&
                    sameChat && c.openId.isNotBlank() && c.messageCount != 0L) {
                    checks[key] = ReportCheck(b.profile, c.openId, baseline, stampMs, c.messageCount)
                }
            }
            val isUnread = when {
                open -> false
                baseline >= 0 && stampMs > baseline && (c.messageCount ?: 1) != 0L -> true
                else -> wasUnread
            }
            e.putBoolean("u|$key", isUnread)
            e.putLong("b|$key", maxOf(baseline, stampMs))
            e.putString("s|$key", c.openId)
            if (isUnread && !b.meta.hidden) out += b.profile
        }
        e.apply()
        return out
    }

    @Synchronized
    internal fun reportCheck(account: String, profile: String): ReportCheck? = checks[k(account, profile)]

    /** A manual mark, newer activity or another session invalidates the outstanding read. */
    @Synchronized
    internal fun settle(account: String, check: ReportCheck, body: JsonObject?): Boolean {
        val key = k(account, check.profile)
        if (checks[key] !== check) return false
        checks.remove(key)
        if (body == null || !check.quiet(body)) return false
        prefs.edit().putBoolean("u|$key", false).apply()
        return true
    }

    @Synchronized
    fun markRead(account: String, bot: Bot, nowMs: Long): Set<String> {
        // Move the baseline past what was read too, or the next roster (whose activity is newer than the last
        // baseline) brings the dot straight back.
        val key = k(account, bot.profile)
        val seen = maxOf(prefs.getLong("b|$key", -1L), ((bot.canonical?.lastActive ?: 0.0) * 1000).toLong(), nowMs)
        prefs.edit().putLong("b|$key", seen).commit()
        return mark(account, bot, false)
    }

    /** The row menu's Mark as Unread: the dot stays until the bot's chat is opened (or Mark as Read). */
    @Synchronized
    fun markUnread(account: String, bot: Bot): Set<String> = mark(account, bot, true)

    /** [all-gateways] What this phone last saw of [profile]'s Bot Chat on [account], in epoch ms (null: never seen). */
    @Synchronized
    fun baselineMs(account: String, profile: String): Long? = prefs.getLong("b|${k(account, profile)}", -1L).takeIf { it >= 0 }

    /** [all-gateways] The bots of [account] still unread on this phone (its own dots, kept while another gateway is in use). */
    @Synchronized
    fun unreadSet(account: String): Set<String> = prefs.all.filter { it.key.startsWith("u|${net.sitekings.hermeshq.gateways.AccountScope.id(account)}|") && it.value == true }
        .map { it.key.substringAfterLast('|') }.toSet()

    private fun mark(account: String, bot: Bot, unread: Boolean): Set<String> {
        checks.remove(k(account, bot.profile))
        prefs.edit().putBoolean("u|${k(account, bot.profile)}", unread).commit()
        return prefs.all.filter { it.key.startsWith("u|${net.sitekings.hermeshq.gateways.AccountScope.id(account)}|") && it.value == true }
            .map { it.key.substringAfterLast('|') }.toSet()
    }
}
