package org.example.project.scheduler.domain

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant
import org.example.project.scheduler.model.Category
import org.example.project.scheduler.model.CategoryId
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.model.WellKnownIds

/**
 * User 2026-12-01: *"By default there must be a button in the left-side menu of the task scheduler that opens a window
 * showing two rows. The first says 'Claude: [percentage]' and the second says 'Gemini: [percentage]'. Both have the
 * category 'token limits'. By default, there is a category 'token limits'. A quota associated with this category
 * progresses only on tasks associated with the category 'can use token'. By default, a task is associated to the
 * category 'can use token'."*
 *
 * Said in the app's model, nothing beside it:
 *  - two categories the app ships, [TOKEN_LIMITS_ID] and [CAN_USE_TOKEN_ID] — ordinary categories, renamed or deleted
 *    by the user like any other;
 *  - what "progresses only on tasks of" means is a setting of the category the quota carries
 *    ([Category.quotasProgressOn]): [TOKEN_LIMITS_ID]'s is [CAN_USE_TOKEN_ID], and the user can give it to any category;
 *  - two quotas, Claude and Gemini, children of [TOKEN_LIMITS_ID] in the element tree;
 *  - a task carries [CAN_USE_TOKEN_ID] by default: every new one through its default configuration
 *    ([NewTaskDefaults.categoryIds]), every task the account held when this was put in, once ([withTokenLimits]).
 */
object TokenLimits {
    const val TOKEN_LIMITS_ID: String = "category/app/token-limits"
    const val CAN_USE_TOKEN_ID: String = "category/app/can-use-token"
    const val CLAUDE_QUOTA_ID: String = "quota/app/claude"
    const val GEMINI_QUOTA_ID: String = "quota/app/gemini"

    /** The [SchedulerState.appSeeded] mark: put in once, so what the user deletes or takes off stays so. */
    const val SEEDED: String = "token-limits"

    /** The element key of the category "token limits": what the left-side menu's window lists the children of. */
    val TOKEN_LIMITS_KEY: String get() = ElementTree.categoryKey(CategoryId(TOKEN_LIMITS_ID))

    /**
     * [state] with the token limits put in, once ([SEEDED]): the two categories, the two quotas under "token limits", and
     * "can use token" given to every task (the root aside). A default, not something the user did: no History Unit, as
     * the app's other categories ([ContextDomain.withAppCategories]). The quotas run over the week they are put in,
     * from its Monday, every week.
     */
    fun withTokenLimits(state: SchedulerState, nowMillis: Long, timeZone: TimeZone): SchedulerState {
        if (SEEDED in state.appSeeded) return state
        val canUse = CategoryId(CAN_USE_TOKEN_ID)
        val limits = CategoryId(TOKEN_LIMITS_ID)
        var categories = state.categories
        if (categories.none { it.id == canUse }) categories = categories + Category(id = canUse, title = "can use token")
        if (categories.none { it.id == limits }) categories = categories + Category(id = limits, title = "token limits", quotasProgressOn = listOf(canUse))
        val (weekStart, weekEnd) = weekOf(nowMillis, timeZone)
        var quotas = state.quotas
        var links = state.elementLinks
        for ((id, title) in listOf(CLAUDE_QUOTA_ID to "Claude", GEMINI_QUOTA_ID to "Gemini")) {
            if (quotas.none { it.id == id }) {
                quotas = quotas + NewElementDefaults.newQuota(state.newQuotaDefaults, id, nowMillis, weekStart, weekEnd).copy(title = title)
            }
            val child = SearchDomain.Kind.Quota.name + "/" + id
            if (links.none { it.parent == TOKEN_LIMITS_KEY && it.child == child }) {
                val rank = (links.filter { it.parent == TOKEN_LIMITS_KEY }.maxOfOrNull { it.rank } ?: -1.0) + 1.0
                links = links + ElementLink(ElementTree.linkId(TOKEN_LIMITS_KEY, child), TOKEN_LIMITS_KEY, child, rank)
            }
        }
        val tasks = state.tasks.mapValues { (id, task) ->
            if (id == WellKnownIds.ROOT_TASK || canUse in task.categoryIds) task else task.copy(categoryIds = task.categoryIds + canUse)
        }
        return state.copy(
            categories = categories,
            quotas = quotas,
            elementLinks = links,
            tasks = tasks,
            appSeeded = state.appSeeded + SEEDED,
        )
    }

    /** The week [nowMillis] is in, from its Monday 00:00, in [timeZone]. */
    fun weekOf(nowMillis: Long, timeZone: TimeZone): Pair<Long, Long> {
        val date = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(timeZone).date
        val monday = date.minus(DatePeriod(days = date.dayOfWeek.ordinal - DayOfWeek.MONDAY.ordinal))
        val start = monday.atStartOfDayIn(timeZone).toEpochMilliseconds()
        return start to start + QuotaDomain.DEFAULT_LOOP_MILLIS
    }

    /**
     * **The categories of tasks a quota progresses on** — those its categories say ([Category.quotasProgressOn]), all of
     * them together; empty: it progresses whatever is done, as every quota did before.
     */
    fun progressesOn(state: SchedulerState, quotaId: String): Set<CategoryId> {
        val key = SearchDomain.Kind.Quota.name + "/" + quotaId
        val parents = state.elementLinks.filter { it.child == key }.mapTo(HashSet()) { it.parent }
        if (parents.isEmpty()) return emptySet()
        return state.categories.filter { ElementTree.categoryKey(it.id) in parents }.flatMapTo(LinkedHashSet()) { it.quotasProgressOn }
    }

    /**
     * **When a quota may progress over `[fromMillis, toMillis)`**: null where it is not gated ([progressesOn] empty);
     * else the stretches a task carrying one of those categories is on the line — what was done (its record) and what is
     * planned (its blocks, repeats expanded) — merged, in order. A scan, asked when the state or the loop changes
     * ([QuotaDomain.profile]'s callers remember it), never per tick.
     */
    fun progressSpans(state: SchedulerState, quotaId: String, fromMillis: Long, toMillis: Long, timeZone: TimeZone): List<Pair<Long, Long>>? {
        val on = progressesOn(state, quotaId)
        if (on.isEmpty()) return null
        if (toMillis <= fromMillis) return emptyList()
        val tasks = state.tasks.values.filter { task -> task.categoryIds.any { it in on } }
        val ids = tasks.mapTo(HashSet()) { it.id }
        val raw = ArrayList<Pair<Long, Long>>()
        for (task in tasks) for (r in task.record) {
            if (r.startEpochMillis < toMillis && r.endEpochMillis > fromMillis) raw += maxOf(r.startEpochMillis, fromMillis) to minOf(r.endEpochMillis, toMillis)
        }
        if (ids.isNotEmpty()) {
            for (panel in PanelRepeats.expand(state.panels, fromMillis, toMillis, timeZone)) {
                val task = panel.taskId ?: continue
                if (task !in ids || panel.isRestrictivePeriod) continue
                if (panel.startEpochMillis < toMillis && panel.endEpochMillis > fromMillis) {
                    raw += maxOf(panel.startEpochMillis, fromMillis) to minOf(panel.endEpochMillis, toMillis)
                }
            }
        }
        return merged(raw)
    }

    /** [spans] sorted and joined where they touch or overlap. */
    fun merged(spans: List<Pair<Long, Long>>): List<Pair<Long, Long>> {
        val out = ArrayList<Pair<Long, Long>>()
        for ((s, e) in spans.filter { it.second > it.first }.sortedBy { it.first }) {
            val last = out.lastOrNull()
            if (last != null && s <= last.second) out[out.size - 1] = last.first to maxOf(last.second, e) else out += s to e
        }
        return out
    }
}
