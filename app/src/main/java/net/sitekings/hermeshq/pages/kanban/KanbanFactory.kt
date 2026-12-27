package net.sitekings.hermeshq.pages.kanban

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.sitekings.hermeshq.ui.LocalChatColors
import net.sitekings.hermeshq.ui.kit.listPanelColor
import java.time.Duration
import java.time.Instant

/** Where a task stands on the way to finished work. [NEEDS_YOU] leads: only a person can move those on. */
enum class FactoryStage(val title: String, val help: String) {
    NEEDS_YOU("Needs You", "Waiting for your answer, a tool or an assignee"),
    FIND("Find", "Ideas and tasks that can’t start yet"),
    BUILD("Build", "Bots are working on these or pick them up next"),
    CHECK("Check", "A bot is checking the work"),
    SHIP("Ship", "Finished in the last seven days"),
}

/** The board as a build line: every task's stage, and how much work finishes. Pure; times are epoch seconds. */
class KanbanFactory(tasks: List<KanbanTask>, unattended: Boolean, now: Instant = Instant.now()) {
    val stages: Map<FactoryStage, List<KanbanTask>>
    val working = tasks.count { it.status == "running" }
    val finished: Int
    /** Finished in the seven days before those. */
    val before: Int
    /** Finished over a week ago, or at an unknown time. They stay under Done on the board. */
    val earlier: Int
    /** Median time from added to finished, over the last seven days. */
    val pace: Duration?

    init {
        val done = tasks.filter { it.status == "done" }
        val ages = done.associateWith { since(it.completedAt, now) }
        val recent = done.filter { t -> ages[t]?.let { it < WEEK } == true }.sortedBy { ages[it] }
        finished = recent.size
        before = ages.values.count { it != null && it >= WEEK && it < WEEK.multipliedBy(2) }
        earlier = done.size - recent.size
        stages = tasks.filter { it.status != "done" }.groupBy { stage(it, unattended) }
            .mapValues { (_, rows) -> rows.sortedByDescending { it.status == "running" } } + (FactoryStage.SHIP to recent)
        val spans = recent.mapNotNull { t ->
            val start = t.createdAt?.takeIf { it > 0 } ?: return@mapNotNull null
            ((t.completedAt ?: return@mapNotNull null) - start).takeIf { it >= 0 }
        }.sorted()
        val middle = spans.size / 2
        pace = when {
            spans.isEmpty() -> null
            spans.size % 2 == 1 -> spans[middle]
            else -> (spans[middle - 1] + spans[middle]) / 2
        }?.let { Duration.ofSeconds(it.toLong()) }
    }

    companion object {
        private val WEEK = Duration.ofDays(7)

        /** Hermes gives up on a worker after an hour without a sign of life. Say so well before that. */
        private val QUIET = Duration.ofMinutes(15)
        private val pullAddress = Regex("https://github\\.com/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+/pull/([1-9][0-9]{0,9})")

        private fun since(seconds: Double?, now: Instant): Duration? =
            seconds?.takeIf { it > 0 }?.let { Duration.between(Instant.ofEpochMilli((it * 1000).toLong()), now) }

        /**
         * Dependency and retry blocks clear by themselves; a status this app doesn't know goes to a person.
         * [unattended]: the gateway said no default bot takes unassigned tasks.
         */
        fun stage(task: KanbanTask, unattended: Boolean): FactoryStage = when (task.status) {
            "triage", "todo", "scheduled" -> FactoryStage.FIND
            "ready" -> if (unattended && task.assignee == null) FactoryStage.NEEDS_YOU else FactoryStage.BUILD
            "running" -> FactoryStage.BUILD
            "review" -> FactoryStage.CHECK
            "done" -> FactoryStage.SHIP
            "blocked" -> when (task.blockKind) {
                "dependency" -> FactoryStage.FIND
                "transient" -> FactoryStage.BUILD
                else -> FactoryStage.NEEDS_YOU
            }
            else -> FactoryStage.NEEDS_YOU
        }

        fun span(time: Duration): String = when {
            time.toDays() > 0 -> "${time.toDays()} ${if (time.toDays() == 1L) "day" else "days"}"
            time.toHours() > 0 -> "${time.toHours()} hr"
            else -> "${time.toMinutes().coerceAtLeast(1)} min"
        }

        /** What Factory adds under a task's own meta line ([KanbanModel.rowMeta] has the bot, block reason and run time). */
        fun lines(task: KanbanTask, now: Instant = Instant.now()): List<KanbanModel.MetaBit> = buildList {
            if (task.status == "running") since(task.lastHeartbeatAt, now)?.takeIf { it >= QUIET }
                ?.let { add(KanbanModel.MetaBit("No activity for ${span(it)}", alert = true)) }
            // Hermes retries such a task by itself, without counting a failure, and says why only here.
            if (task.status == "ready" && task.lastFailureError?.contains("exited rate-limited") == true)
                add(KanbanModel.MetaBit("Model credits or limit reached", alert = true))
            val failures = task.consecutiveFailures ?: 0
            if (failures > 0) add(KanbanModel.MetaBit(if (failures == 1) "Last run failed" else "Last $failures runs failed", alert = true))
            // Hermes finishes such a task only once the required checks pass. It says nothing about merging.
            task.completionContract?.let(pullAddress::matchEntire)?.let {
                add(KanbanModel.MetaBit("Pull request #${it.groupValues[1]}" + if (task.status == "done") " · Checks passed" else ""))
            }
        }
    }
}

/** The numbers above the stages. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FactoryPace(factory: KanbanFactory) {
    val colors = LocalChatColors.current
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 6.dp).clip(RoundedCornerShape(26.dp))
            .background(listPanelColor().copy(alpha = 0.84f)).padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        listOf(
            "Working now" to "${factory.working}",
            "Finished in 7 days" to "${factory.finished}",
            "The 7 days before" to "${factory.before}",
            "Typical time to finish" to (factory.pace?.let(KanbanFactory::span) ?: "–"),
        ).forEach { (label, value) ->
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(label, fontSize = 13.sp, color = colors.secondaryText)
                Text(value, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
internal fun FactoryHeading(stage: FactoryStage, count: Int) {
    val colors = LocalChatColors.current
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 12.dp)
            .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
            .background(listPanelColor().copy(alpha = 0.84f)).padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 4.dp)
            .semantics(mergeDescendants = true) { heading() },
    ) {
        Text(
            "${stage.title} · $count", fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
            color = if (stage == FactoryStage.NEEDS_YOU) colors.danger else MaterialTheme.colorScheme.onSurface,
        )
        Text(stage.help, fontSize = 13.sp, color = colors.secondaryText)
    }
}
