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
import org.example.project.scheduler.model.QuotaLookTime
import org.example.project.scheduler.model.WellKnownIds
import org.example.project.scheduler.state.SchedulerState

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
 *
 * User 2027-01-01 (*"A new user wants to add a large element on a day where the user can't use Gemini. By default, all tasks
 * allow the user to use Gemini. The Gemini quota element … must be adjusted automatically. The user can see the ideal quota
 * in 5h as well."*): a third category, [NO_GEMINI_ID] "can't use Gemini", which no task carries until the user says so, and
 * which stops the Gemini quota alone ([Category.stopsQuotas]); and Gemini is looked at in 5 h ([withNoGemini]).
 */
object TokenLimits {
    const val TOKEN_LIMITS_ID: String = "category/app/token-limits"
    const val CAN_USE_TOKEN_ID: String = "category/app/can-use-token"
    const val CLAUDE_QUOTA_ID: String = "quota/app/claude"
    const val GEMINI_QUOTA_ID: String = "quota/app/gemini"
    const val NO_GEMINI_ID: String = "category/app/no-gemini"

    /** The [SchedulerState.appSeeded] mark: put in once, so what the user deletes or takes off stays so. */
    const val SEEDED: String = "token-limits"

    /** The mark of [withNoGemini]: its own, so an account that has the token limits already is given it too. */
    const val NO_GEMINI_SEEDED: String = "no-gemini"

    /** The element key of the category "token limits": what the left-side menu's window lists the children of. */
    val TOKEN_LIMITS_KEY: String get() = ElementTree.categoryKey(CategoryId(TOKEN_LIMITS_ID))

    /**
     * [state] with the token limits put in, once ([SEEDED]): the two categories, the two quotas under "token limits", and
     * "can use token" given to every task (the root aside). A default, not something the user did: no History Unit, as
     * the app's other categories ([ContextDomain.withAppCategories]). The quotas run over the week they are put in,
     * from its Monday, every week.
     */
    fun withTokenLimits(state: SchedulerState, nowMillis: Long, timeZone: TimeZone): SchedulerState =
        withNoGemini(withTwoLimits(state, nowMillis, timeZone))

    /**
     * [state] with the category "can't use Gemini" put in and Gemini looked at in 5 h, once ([NO_GEMINI_SEEDED]). An account
     * whose Gemini quota was deleted is given neither.
     */
    private fun withNoGemini(state: SchedulerState): SchedulerState {
        if (NO_GEMINI_SEEDED in state.appSeeded) return state
        val marked = state.copy(appSeeded = state.appSeeded + NO_GEMINI_SEEDED)
        if (state.quotas.none { it.id == GEMINI_QUOTA_ID }) return marked
        val id = CategoryId(NO_GEMINI_ID)
        return marked.copy(
            categories =
                if (state.categories.any { it.id == id }) state.categories
                else state.categories + Category(id = id, title = "can't use Gemini", stopsQuotas = listOf(GEMINI_QUOTA_ID)),
            quotas =
                state.quotas.map { quota ->
                    if (quota.id != GEMINI_QUOTA_ID || quota.lookTimes.any { it.minutesFromNow != null }) quota
                    else QuotaDomain.healed(quota.copy(lookTimes = listOf(QuotaLookTime(minutesFromNow = QuotaDomain.DEFAULT_LOOK_MINUTES)) + quota.lookTimes))
                },
        )
    }

    private fun withTwoLimits(state: SchedulerState, nowMillis: Long, timeZone: TimeZone): SchedulerState {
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

    /** The categories whose tasks stop [quotaId] ([Category.stopsQuotas]). */
    fun stoppedBy(state: SchedulerState, quotaId: String): Set<CategoryId> =
        state.categories.filter { quotaId in it.stopsQuotas }.mapTo(LinkedHashSet()) { it.id }
}
