package org.example.project.scheduler.domain

import org.example.project.scheduler.model.TaskId

/**
 * `side-dev/README.md` *Restrictive Period*: **a restrictive period is a start, an end and a KIND**, and
 * *"each task has a resilience value for each kind of restrictive period from 0 to 1. It is a multiplier for
 * the task's priority percentage during that restrictive period."*
 *
 * That one sentence replaces every boolean the app used to carry about where a task may run. A resilience of
 * `0` forbids the task inside the period, `1` leaves it untouched, and anything between scales its share for
 * as long as the period lasts — so "on screen" is not a flag: it is exactly **a resilience of 0 to the kind
 * [NO_SCREEN]**, read through [resilienceFor] like every other kind.
 *
 * Built in are the elements of `docs/scheduler/default constraints and optimization goals.md` and PRD §8's two calendar LAYERS, sentences the
 * user must be able to say as well as read off a lock history:
 * - [INACTIVITY] / [SLEEP] — the README's *"no task allowed"*, split in two because the calendar always
 *   drew and named them apart: the kind of every grey stretch, and the kind of a §17 sleep window. Their default
 *   resilience is `0`; [INACTIVITY] is the one kind a task may not be given a value for at all ([isResilienceEditable]).
 * - [NO_SCREEN] — no "exhausting the eyes": *"no on-screen task"*.
 * - [LOOKING_AWAY] and [NO_BREAK] — *"looking 20 feet away"* and *"no break"*.
 * - [BEFORE_BED] — PRD §17's wind-down: **the hour before bed is covered by the period "before bed"**. It
 *   used to be a hard-coded extension of the sleep obstacle, which is a second mechanism for "where may this
 *   task run" and therefore the mistake this model exists to prevent. As a KIND it is one period like any
 *   other. It turns nobody away by itself: it is "looking 20 feet away", so whoever needs no screen may be in it
 *   ([DEFAULT_COMBINATIONS]).
 * - [BREAK_20S], [BREAK_5MIN], [BREAK_15MIN] ([BREAK_KINDS]) — the three screen breaks, the same way.
 * - [NO_COMPUTER_UNLOCKED] / [NO_PHONE_UNLOCKED] — PRD §8's two layers, ASSERTED. Each hatches its own
 *   layer and restricts nothing by itself; where the two overlap the stretch is a no-screen period, which is
 *   the layers' own definition ([SchedulerDomain.assertedNoScreenRanges]).
 *
 * **Every other kind is the user's** ([org.example.project.scheduler.state.SchedulerState.periodKinds]),
 * defined by the task edit window's `+`. **A kind the user has just defined is added to every task at the
 * default value `0`** — a restrictive period restricts, so a new one turns everybody away until the period's
 * own edit window hands somebody a value above zero. Nothing is written to a single task to say so: absence
 * *is* the default ([defaultResilience]), exactly as `shortcutBindings` holds overrides only, which is what
 * makes defining a kind free however many tasks the account holds and what makes a task created *later*
 * carry the same answer as the ones that were there.
 *
 * [NO_SCREEN]'s default is `1`, and it has to be: "on screen" is a `0` against it
 * ([org.example.project.scheduler.model.Task.DEFAULT_RESILIENCE]), so an off-screen task is exactly one that
 * never overrode it. The two one-sided layer kinds share that default for a different reason — they are not
 * restrictions at all until they overlap each other.
 */
object PeriodKinds {
    /**
     * **A stretch nothing at all is scheduled in** — the app's grey: a past hour no panel covers, a period the
     * user drew to say nothing happened, and the three dynamic periods (§ *3 Dynamic Restrictive Period*).
     *
     * With [SLEEP] it replaces the README's single `no task allowed`, which was ONE kind doing two jobs: the
     * calendar has always drawn and named the two separately ("Inactivity", "Sleep"), the user says them
     * separately, and a chooser offering `no task allowed` could not offer either of the words the rest of the
     * app uses. Splitting them is what makes **the kind the user's own word** — so a kind needs no second name
     * for the menus, which is the drift three spellings of this one had already started.
     *
     * "Always allows no tasks": its resilience is `0` and [isResilienceEditable] refuses to write one, exactly
     * as `no task allowed`'s was — the split renames and divides, it does not change what a grey period does.
     */
    const val INACTIVITY: String = "inactivity"

    /**
     * **A sleep window** — PRD §17's own periods, and one the user may draw by hand like any other kind.
     * [INACTIVITY]'s twin: the other half of the README's `no task allowed`, and the same rules (nothing is
     * placed, no resilience to write).
     *
     * Being a KIND is all it is. What makes a §17 window a §17 window is still the schedule that laid it and
     * the `sleep` flag it carries — the carving, the block bridging and the rest-pose reading all key on that,
     * not on the kind — so a hand-drawn `sleep` period is a grey period that admits nobody, in exactly the way
     * a hand-drawn `before bed` period is: the same statement, made by a hand instead of by the rule.
     */
    const val SLEEP: String = "sleep"

    /**
     * `side-dev/README.md`'s "no on-screen task" — what the modes and the recurrence bars are written in —
     * **under the name the calendar says it in**. The README's spelling was the stored one until 2026-09-12,
     * which made it the third of three names for one kind (the stored one, the chooser's "no screen", the
     * panel's "No screen"); the kinds are the user's words now and the spellings a payload may hold are
     * healed by [migrateStoredKind].
     */
    const val NO_SCREEN: String = "no screen"

    /**
     * **"looking 20 feet away"** (the default rules until 2026-12-27; a kind like another since, kept for the lines that hold it): each of the three breaks, "sleep" and
     * the hour before bed were. A 20s break is not asked for less than 20
     * minutes after 20 seconds of it.
     */
    const val LOOKING_AWAY: String = "looking 20 feet away"

    /** **"no break"** (likewise): *""no break" → "exhausting the eyes""*, so none of the breaks, which are each without it. */
    const val NO_BREAK: String = "no break"

    /**
     * **Where nothing puts "exhausting the eyes"**, whoever runs there: the marker `SchedulerDomain.breakEnvironment` lays for the break
     * machine alone ([BreakMachine.aroundOf]). Nothing else reads it, and nothing draws it.
     */
    const val EYES_REST: String = "eyes rest"

    /** **Where the screen tasks are "light eye-strain"**, outside of [EYES_REST]: a marker as it is ([EyeBreaks.Around.less]). */
    const val EYES_LESS: String = "eyes less"

    /**
     * **Where a screen break of [label] cannot be chosen** (R42, R78): the kind of the marker periods
     * `SchedulerDomain.breakEnvironment` lays over a block the user placed of a task that refuses the break. Read by the
     * break machine alone ([SchedulerDomain.dynamicPeriodSpecs] -> [DynamicPeriods.Spec.refused]); it covers nothing, no
     * task is asked about it, and nothing draws it.
     */
    fun breakRefusedKind(label: String): String = "$BREAK_REFUSED_PREFIX$label"

    /** The prefix of every [breakRefusedKind]. */
    const val BREAK_REFUSED_PREFIX: String = "break refused: "

    /**
     * **Where the user placed a screen break of [label]** (`calendar requirements.md`: a block the user adds or drags is
     * theirs, of its own kind): the kind of the marker periods `SchedulerDomain.breakEnvironment` lays over a period of
     * the break's kind the user placed. Read by the break machine alone ([DynamicPeriods.Spec.placed]): the line enters
     * that break there, as any break of the label. Nothing else reads it, and nothing draws it (the period is drawn).
     */
    fun breakPlacedKind(label: String): String = "$BREAK_PLACED_PREFIX$label"

    /** The prefix of every [breakPlacedKind]. */
    const val BREAK_PLACED_PREFIX: String = "break placed: "

    /**
     * **Where the user removed a screen break of [label]** — a period "x -> no B" of the break's own kind
     * (`calendar requirements.md`; a break dragged leaves one where it no longer is). Read by the break machine alone
     * ([DynamicPeriods.Spec.removed]): a break banked there is no more, in history as on the calendar.
     */
    fun breakRemovedKind(label: String): String = "$BREAK_REMOVED_PREFIX$label"

    /** The prefix of every [breakRemovedKind]. */
    const val BREAK_REMOVED_PREFIX: String = "break removed: "

    /**
     * **Where a task that does not need the eyes would be in a screen break of [label]** ([InTheBreaks]): laid by
     * `SchedulerDomain.breakEnvironment` for a plan in the making, read by the break machine alone ([DynamicPeriods.Spec.filled]).
     */
    fun breakFilledKind(label: String): String = "$BREAK_FILLED_PREFIX$label"

    /** The prefix of every [breakFilledKind]. */
    const val BREAK_FILLED_PREFIX: String = "break filled: "

    /**
     * **Where a task that does not need the eyes is planned, and will pause for a screen break of [label]**: laid by
     * `SchedulerDomain.breakEnvironment`, read by the break machine alone ([DynamicPeriods.Spec.pausing]).
     */
    fun breakPausedKind(label: String): String = "$BREAK_PAUSED_PREFIX$label"

    /** The prefix of every [breakPausedKind]. */
    const val BREAK_PAUSED_PREFIX: String = "break paused: "

    /**
     * **Where a screen break of [label] cannot begin, for what the user's rules would then ask because of it**: laid by
     * `SchedulerDomain.breakEnvironment`, read by the break machine alone ([DynamicPeriods.Spec.notFrom]).
     */
    fun breakNotFromKind(label: String): String = "$BREAK_NOT_FROM_PREFIX$label"

    /** The prefix of every [breakNotFromKind]. */
    const val BREAK_NOT_FROM_PREFIX: String = "no break from: "

    /**
     * **What a screen break of [label] keeps out around it once it is there, by what the user's rules ask because of it**: the breaks of
     * [other], from [fromMillis] to [toMillis] after its start. Laid by `SchedulerDomain.breakEnvironment` for the whole line, read
     * by the break machine alone ([DynamicPeriods.Spec.keeps]).
     */
    fun breakKeepsKind(label: String, other: String, fromMillis: Long, toMillis: Long): String = "$BREAK_KEEPS_PREFIX$label/$other/$fromMillis/$toMillis"

    /** What a [breakKeepsKind] of [label] says, or null when [kind] is not one. */
    fun keptOutBy(label: String, kind: String): DynamicPeriods.Keeps? {
        if (!kind.startsWith("$BREAK_KEEPS_PREFIX$label/")) return null
        val (other, from, to) = kind.removePrefix("$BREAK_KEEPS_PREFIX$label/").split('/')
        return DynamicPeriods.Keeps(other, from.toLong(), to.toLong())
    }

    /** The prefix of every [breakKeepsKind]. */
    const val BREAK_KEEPS_PREFIX: String = "break keeps out: "

    /**
     * `docs/scheduler/calendar requirements.md`: *"If the user wants to remove B at [20, 70], under the hood it actually
     * doesn't remove B but places a period x outlined in blue with 'x -> no B'. The generated script can't remove x."*
     * The kind of that period for the task B: every task may run in it ([defaultResilience] `1`) except B, whose
     * resilience to it is `0` whatever its tree rules say ([resilienceFor] with B's id). Not a kind the user edits or
     * picks ([isResilienceEditable], [isUserDefined]); it carries no companion.
     */
    fun noTaskKind(taskId: TaskId): String = "$NO_TASK_PREFIX${taskId.value}"

    /** The task a [noTaskKind] period refuses, or null when [kind] is not one. */
    fun refusedTaskOf(kind: String): String? = if (kind.startsWith(NO_TASK_PREFIX)) kind.removePrefix(NO_TASK_PREFIX) else null

    const val NO_TASK_PREFIX: String = "no task: "

    /**
     * `docs/scheduler/calendar requirements.md` for a PERIOD B of kind [kind]: removing it places a period x "x -> no B"
     * of this kind over its span. Every task may run in it ([resilienceFor] `1`: it says nothing of tasks); what it
     * refuses is [kind] itself, so the rules that lay that kind give way to it — the night and the hour before bed
     * ([SchedulerDomain.placedRefusing]), the screen breaks ([SchedulerDomain.breakRefusals]) — and, for "no screen",
     * everything that carries it. Not a kind the user edits or picks; it carries no companion.
     */
    fun noPeriodKind(kind: String): String = "$NO_PERIOD_PREFIX$kind"

    /** The period kind a [noPeriodKind] period refuses, or null when [kind] is not one. */
    fun refusedPeriodOf(kind: String): String? = if (kind.startsWith(NO_PERIOD_PREFIX)) kind.removePrefix(NO_PERIOD_PREFIX) else null

    /**
     * The periods one of [kind] keeps out by itself: a "no B" keeps B ([refusedPeriodOf]); a "no break" the three of them, and "no screen",
     * *""no break" → "exhausting the eyes""* (the default rules until 2026-12-27).
     */
    fun periodsKeptOutBy(kind: String): Set<String> = if (kind == NO_BREAK) BREAK_KINDS.toSet() + NO_SCREEN else setOfNotNull(refusedPeriodOf(kind))

    const val NO_PERIOD_PREFIX: String = "no period: "

    /**
     * The kind of a period where one of some tasks must be and so nobody else ([RestrictivePeriod.only] names them:
     * [OnlyTasks]). The kind itself refuses nobody: who may run is [PlanWindow.of]'s to read. Never a panel, never the
     * user's to pick or edit.
     */
    const val ONLY_TASKS: String = "only tasks:"

    /** [ONLY_TASKS]'s other half: the kind of a period some tasks may not be in ([RestrictivePeriod.without] names them). */
    const val NO_TASKS: String = "no tasks:"

    /** Whether a period of [kind] names the tasks it is about ([ONLY_TASKS], [NO_TASKS]) instead of asking their resilience. */
    fun namesTasks(kind: String): Boolean = kind == ONLY_TASKS || kind == NO_TASKS

    /** Whether [kind] is a removal's "x -> no B" ([noTaskKind], [noPeriodKind]). */
    fun isRemovalKind(kind: String): Boolean = refusedTaskOf(kind) != null || refusedPeriodOf(kind) != null

    /**
     * PRD §17's wind-down: the kind the hour before each §17 bedtime is covered by
     * ([org.example.project.scheduler.domain.SchedulerDomain.beforeBedPanels]). Built in because the sleep
     * schedule lays periods of it by itself — the user can no more delete it than they can delete "no task
     * allowed" — but an ordinary editable kind in every other respect ([isResilienceEditable]): "not this in the hour
     * before bed" is a resilience of `0` to it.
     */
    const val BEFORE_BED: String = "before bed"

    /**
     * PRD §8 calendar LAYERS, said by the USER instead of by the OS: **a period the user draws to assert that
     * no computer of theirs was unlocked** — the same sentence
     * [org.example.project.scheduler.domain.SchedulerDomain.ActivityLayer.NoComputerUnlocked]'s hatch makes
     * when it is read off the lock history.
     *
     * It exists because the layer had no way of being *stated*: the hatch was evidence only (the OS record,
     * plus the "I'm away" button for the device the app is running on), so a stretch the user knew nobody was
     * at a computer for could not be put on the calendar unless they were willing to claim the phone was down
     * too. As a KIND it is one period like any other — chosen from the one "add…" chooser, edited in the one
     * period editor, removed with "Remove".
     *
     * **It restricts nothing on its own** ([defaultResilience] is `1`, like [NO_SCREEN]'s): one locked screen
     * is not "no screen", and the app's tasks are on-screen or off-screen, not per-device. What restricts is
     * the OVERLAP — a stretch carrying this kind *and* [NO_PHONE_UNLOCKED] is where both layers fall, which is
     * the definition of a no-screen period, and
     * [org.example.project.scheduler.domain.SchedulerDomain.companionPeriods] is the one place that
     * intersection is taken. So the two one-sided kinds never grow a scheduling rule of their own: they feed
     * the rule [NO_SCREEN] already has.
     */
    const val NO_COMPUTER_UNLOCKED: String = "no computer unlocked"

    /** The phone's half of [NO_COMPUTER_UNLOCKED], in every respect. */
    const val NO_PHONE_UNLOCKED: String = "no phone unlocked"

    /**
     * **a computer of the account is unlocked, and the user
     * said nobody is at it** — the "I'm away" button pressed on a computer. *"Mode 3: $now line$ is in either 'not on a
     * computer' or 'not on a phone' periods. 'not on a computer' can't be with 'no computer
     * unlocked'"*: where the computer really is locked the stretch is [NO_COMPUTER_UNLOCKED], never both
     * ([SchedulerDomain.observedNoScreenRegions] takes the real one out of it).
     *
     * A layer kind like the real one ([isLayerKind]): it restricts nothing by itself, and what it makes with the phone's
     * layer is a combination rule ([DEFAULT_COMBINATIONS]: with either phone layer, a "no screen" period).
     */
    const val NOT_ON_A_COMPUTER: String = "not on a computer"

    /** The phone's half of [NOT_ON_A_COMPUTER]: the "I'm away" button pressed on a phone. */
    const val NOT_ON_A_PHONE: String = "not on a phone"

    /**
     * **a screen of the account was on**, said by the user (*"When a device of the account has the screen on → "screen on" (but can be
     * edited later by the user)"*): over what is behind the chip it wins over what the devices recorded ([ScreenOnEdits]). What they
     * recorded themselves is no period of this kind; and it says nothing of who may run.
     */
    const val SCREEN_ON: String = "screen on"

    /** *"When a computer of the account has the screen on → "computer""*: shown on the calendar where one had ([ScreenElements]). */
    const val COMPUTER: String = "computer"

    /** *"When a phone of the account has the screen on → "phone" (can be useful information on the calendar)"*. */
    const val PHONE: String = "phone"

    /** What the devices put on the line. None of them says who may run. */
    val DEVICE_KINDS: Set<String> = linkedSetOf(SCREEN_ON, COMPUTER, PHONE)

    /** *"A continuous "15 squeeze-blinks" stretch of 90 seconds"* (user 2026-12-30): where the sets were and will be ([BlinkSet]). */
    const val SQUEEZE_BLINKS: String = "15 squeeze-blinks"

    /** The kinds the app works out and draws across the column, saying nothing of who may run. */
    val DERIVED_KINDS: Set<String> = DEVICE_KINDS + SQUEEZE_BLINKS

    /**
     * **the kind of the 5-minute screen break**, "looking 20 feet away" like the two others
     * (`docs/scheduler/default constraints and optimization goals.md`, 2026-12-25). So nothing that needs the eyes is in it, and *"Minimize
     * "inactivity""* puts there a task that does not, unless it was given a resilience of `0` to this kind. (Until then a break
     * allowed no task that had not been given more, and its first minute none at all.)
     */
    const val BREAK_5MIN: String = "5min screen break"

    /** **the kind of the 15-minute screen break**: as [BREAK_5MIN]. */
    const val BREAK_15MIN: String = "15min screen break"

    /**
     * **the kind of the 20-second screen break**: as [BREAK_5MIN] (user rule 2026-10-03: *"a 20s screen break is a restrictive
     * period like any other"*).
     */
    const val BREAK_20S: String = "20s screen break"

    /**
     * The kinds of the three screen breaks. Offered by every
     * list of kinds a task can be resilient to (`SchedulerState.allPeriodKinds`), but not [BUILT_IN]: a break is laid by
     * the rules, drawn as the break it is, and has no drawing of its own to keep apart from the others.
     */
    val BREAK_KINDS: List<String> = listOf(BREAK_20S, BREAK_5MIN, BREAK_15MIN)

    /**
     * The kinds the README itself names (its grey one as two) plus the one PRD §17 lays and the two that
     * state a LAYER; the rest of the list is the account's.
     * A payload that predates [BEFORE_BED] and holds a *user-defined* kind of that very name decodes into
     * this one (`SchedulerStateCodec` keeps only [isUserDefined] names), which is the right healing: the
     * tasks' overrides are keyed by the name, so they go on answering for the period they were written for.
     */
    val BUILT_IN: List<String> =
        listOf(
            INACTIVITY, SLEEP, NO_SCREEN, BEFORE_BED, NO_COMPUTER_UNLOCKED, NO_PHONE_UNLOCKED,
            NOT_ON_A_COMPUTER, NOT_ON_A_PHONE, LOOKING_AWAY, NO_BREAK, SCREEN_ON, COMPUTER, PHONE,
            SQUEEZE_BLINKS,
        )

    /**
     * **The kinds that are no element of `docs/scheduler/` any more** (it dropped "no computer unlocked", "no phone unlocked", "not on a …"
     * and "no screen" on 2026-12-12, "looking 20 feet away" and "no break" on 2026-12-26, "inactivity" on 2026-12-27, which is only a mode's
     * name; and has one break). They stay readable — an older build stored periods of them, and the plan is written in [NO_SCREEN] and
     * [INACTIVITY] — but the calendar derives none and nothing offers one
     * ([org.example.project.scheduler.state.SchedulerState.offeredPeriodKinds]).
     */
    val FORMER_KINDS: Set<String> by lazy { LAYER_KINDS + setOf(INACTIVITY, NO_SCREEN, LOOKING_AWAY, NO_BREAK, BREAK_20S, BREAK_15MIN) }

    /** The kinds' default "always present with it" sets until 2026-10-01 — the rest had none. */
    val LEGACY_DEFAULT_COMPANIONS: Map<String, Set<String>> =
        linkedMapOf(
            SLEEP to setOf(NO_SCREEN),
            BEFORE_BED to setOf(NO_SCREEN),
            BREAK_5MIN to setOf(NO_SCREEN),
            BREAK_15MIN to setOf(NO_SCREEN),
        )

    /**
     * What each kind brings by default (`docs/scheduler/default constraints and optimization goals.md`, 2026-12-27): *""eye
     * rest and moving" → no ("high eye-strain" or "light eye-strain")"*. "sleep" and "relaxing without screen" bring nothing:
     * they turn tasks away themselves ([defaultResilience]), and a task may be let into the second. The two breaks an older build laid
     * are read as this one.
     */
    val DEFAULT_COMPANIONS: Map<String, Set<String>> =
        linkedMapOf(
            BREAK_20S to setOf(NO_SCREEN),
            BREAK_5MIN to setOf(NO_SCREEN),
            BREAK_15MIN to setOf(NO_SCREEN),
            LOOKING_AWAY to setOf(NO_SCREEN),
        )

    /** The same from 2026-12-25 to 2026-12-27 ([healedCombinations]). */
    private val COMPANIONS_2026_12_25: Map<String, Set<String>> =
        listOf(SLEEP, BEFORE_BED, BREAK_20S, BREAK_5MIN, BREAK_15MIN).associateWith { setOf(LOOKING_AWAY) }

    /**
     * **The combination rules an account starts with** (user
     * rule 2026-09-30: *"when 'not on a computer' and 'no phone unlocked' are present, it is always accompanied
     * by 'no screen' (except if the user changes the period configurations)"*): **each computer layer with each phone
     * layer — real or fake — is a "no screen" period.** Where a computer's and a phone's "nobody here" overlap, nobody is
     * at any screen. Edited in the period edit window ([PeriodCombination], [PeriodKindConfig.combinations]); until the
     * account edits them these are in force. Until 2026-09-30 the real-real case was hard-coded; since 2026-10-01 the
     * four cases are ONE rule, as the user wrote it: *"'no screen' is present when ('no computer unlocked' or 'not on
     * a computer') and ('no phone unlocked' or 'not on a phone')"* ([LAYERS_RULE]).
     *
     * Then its reverse for the periods the user draws ([NO_SCREEN_LAYERS_RULE]). After them, what each kind brings
     * ([DEFAULT_COMPANIONS], each as [companionRule]):
     * - the breaks bring [NO_SCREEN], and [SLEEP] and [BEFORE_BED] nothing;
     * - [INACTIVITY] brings **no** "no screen" period — it says the timeline is empty, not that nobody is at a
     *   screen, and a grey stretch the user drew does not give way to somebody at one;
     * - [NO_SCREEN] CARRIES **neither** layer: since 2026-09-19 it is a period that refuses the tasks with a
     *   resilience of 0 to it, and nothing about computers or phones — only one the user draws brings them, by
     *   [NO_SCREEN_LAYERS_RULE].
     */
    val DEFAULT_COMBINATIONS: List<PeriodCombination> by lazy {
        listOf(LAYERS_RULE, NO_SCREEN_LAYERS_RULE) + DEFAULT_COMPANIONS.map { (kind, companions) -> companionRule(kind, companions) }
    }

    /**
     * [rules], written before 2026-12-27, as they read since: each rule that was the default of its kind is the one of now, or gone
     * where its kind brings nothing any more, and those that are new are there. One the user changed stays as they left it.
     */
    fun healedCombinations(rules: List<PeriodCombination>): List<PeriodCombination> {
        val gone = (LEGACY_DEFAULT_COMPANIONS.keys + COMPANIONS_2026_12_25.keys) - DEFAULT_COMPANIONS.keys
        val goneIds = gone.mapTo(HashSet()) { companionRule(it, setOf(NO_SCREEN)).id }
        // (at the places the defaults have them, so that an account that changed nothing holds the defaults)
        val out = rules.filterNot { it.id in goneIds && it in formerDefaultRules }.map(::healedCombination).toMutableList()
        for (kind in DEFAULT_COMPANIONS.keys - LEGACY_DEFAULT_COMPANIONS.keys) {
            val rule = companionRule(kind, DEFAULT_COMPANIONS.getValue(kind))
            if (out.any { it.id == rule.id }) continue
            val before = DEFAULT_COMBINATIONS.takeWhile { it.id != rule.id }.map { it.id }
            val at = out.indexOfLast { it.id in before }
            out.add(if (at < 0) out.size else at + 1, rule)
        }
        return out
    }

    private val formerDefaultRules: Set<PeriodCombination> by lazy {
        listOf(LEGACY_DEFAULT_COMPANIONS, COMPANIONS_2026_12_25).flatMapTo(HashSet()) { of -> of.map { (kind, companions) -> companionRule(kind, companions) } }
    }

    /** [rule], the default its kind has now where it was the default of it before ([healedCombinations]). */
    fun healedCombination(rule: PeriodCombination): PeriodCombination =
        if (rule in formerDefaultRules) DEFAULT_COMBINATIONS.firstOrNull { it.id == rule.id } ?: rule else rule

    /** `(no computer unlocked or not on a computer) and (no phone unlocked or not on a phone)`, the two layers' formula. */
    private val BOTH_LAYERS: List<PeriodFormulaToken> by lazy {
        listOf(
            PeriodFormulaToken.Open,
            PeriodFormulaToken.Kinds(setOf(NO_COMPUTER_UNLOCKED)),
            PeriodFormulaToken.Or,
            PeriodFormulaToken.Kinds(setOf(NOT_ON_A_COMPUTER)),
            PeriodFormulaToken.Close,
            PeriodFormulaToken.And,
            PeriodFormulaToken.Open,
            PeriodFormulaToken.Kinds(setOf(NO_PHONE_UNLOCKED)),
            PeriodFormulaToken.Or,
            PeriodFormulaToken.Kinds(setOf(NOT_ON_A_PHONE)),
            PeriodFormulaToken.Close,
        )
    }

    /** `(no computer unlocked or not on a computer) and (no phone unlocked or not on a phone)` ⇒ no screen. */
    val LAYERS_RULE: PeriodCombination by lazy {
        PeriodCombination("layers", BOTH_LAYERS, PeriodFormula.of(setOf(NO_SCREEN)))
    }

    /**
     * The other direction, for the periods the user draws (user rule, 2026-10-01: *"By default, when 'no screen' then
     * ('no computer unlocked' or 'not on a computer') and ('no phone unlocked' or 'not on a phone')"*): a "No screen"
     * period the USER stated — drawn on the calendar, or carried by a sleep window or wind-down hour of their Sleep
     * schedule — brings "no computer unlocked" and "no phone unlocked" over its span, except where a computer (or
     * phone) layer, real or fake, is there already, and "not on a …" where the OS saw that device unlocked. A break or a
     * no-screen stretch the layers themselves make is the app's, so it brings nothing ([PeriodCombination.isPlacement],
     * `SchedulerDomain.isUserStated`).
     */
    val NO_SCREEN_LAYERS_RULE: PeriodCombination by lazy {
        PeriodCombination("no-screen-layers", PeriodFormula.of(setOf(NO_SCREEN)), BOTH_LAYERS)
    }

    /**
     * **A default period put back as the app ships it** (the Search window's "Reset", user rule 2026-10-01): the
     * combination rules [current] leaves once every kind of [kinds] — DEFAULT periods, named by their id, which is
     * the fixed name the app gives them ([isUserDefined] false) — is reset.
     *
     * A default rule naming one of them comes back as it ships, matched by its rule id (so one the user edited until
     * it no longer names the kind is still found), in its place or, if the user deleted it, at the end. A rule the
     * user added that names one of them and only default kinds is dropped. A rule that also names one of the
     * account's own kinds is kept: it is that kind's configuration too, which resetting a default period does not
     * touch. Every other rule is left as it is. [current] itself when nothing changes.
     */
    fun combinationsReset(current: List<PeriodCombination>, kinds: Set<String>): List<PeriodCombination> {
        val defaults = DEFAULT_COMBINATIONS.filter { rule -> rule.named.any { it in kinds } }.associateBy { it.id }
        val out = ArrayList<PeriodCombination>(current.size + defaults.size)
        val restored = HashSet<String>()
        for (rule in current) {
            val default = defaults[rule.id]
            when {
                default != null -> if (restored.add(default.id)) out += default
                rule.named.any { it in kinds } && rule.named.none(::isUserDefined) -> Unit
                else -> out += rule
            }
        }
        defaults.values.filter { it.id !in restored }.forEach { out += it }
        return if (out == current) current else out
    }

    /**
     * The four one-field rules [LAYERS_RULE] replaced on 2026-10-01 (same meaning). `SchedulerStateCodec` collapses them
     * back into [LAYERS_RULE] where an older payload still holds all four untouched.
     */
    val LEGACY_LAYER_COMBINATIONS: List<PeriodCombination> by lazy {
        listOf(
            layerRule("layers", NO_COMPUTER_UNLOCKED, NO_PHONE_UNLOCKED),
            layerRule("layers-fake-computer", NOT_ON_A_COMPUTER, NO_PHONE_UNLOCKED),
            layerRule("layers-fake-phone", NO_COMPUTER_UNLOCKED, NOT_ON_A_PHONE),
            layerRule("layers-fake-both", NOT_ON_A_COMPUTER, NOT_ON_A_PHONE),
        )
    }

    /** "A computer layer and a phone layer ⇒ no screen", as one field of both. */
    private fun layerRule(id: String, computer: String, phone: String): PeriodCombination =
        PeriodCombination(id, PeriodFormula.of(setOf(computer, phone)), PeriodFormula.of(setOf(NO_SCREEN)))

    /**
     * What an "always present with it" set was until 2026-10-01, as the rule that replaced it: `when [kind] then
     * [companions]`. `SchedulerStateCodec` folds an older payload's sets into the rules through here.
     */
    fun companionRule(kind: String, companions: Set<String>): PeriodCombination =
        PeriodCombination("companion-$kind", PeriodFormula.of(setOf(kind)), PeriodFormula.of(companions))

    /**
     * **The kind a stored name means** — the one reading of every spelling a payload written before
     * 2026-09-12 may hold, asked by `SchedulerStateCodec` (panels, the account's kind list and every task's
     * resilience map) and by [org.example.project.scheduler.model.TaskPanel.restrictiveKind], which is the
     * single reading of a panel's kind.
     *
     * Two renames to undo, and the second is why this cannot be a plain map: `no task allowed` became TWO
     * kinds, so which one a panel meant is read off the panel — [isSleep] (its `sleep` flag, the thing §17
     * has always marked its own windows with). Everything that is not a panel has no sleep to speak of and
     * lands on [INACTIVITY], which is right: a resilience override or an account kind list naming
     * `no task allowed` was about grey in general.
     *
     * **The resilience map is the one that must not be missed.** A task is on-screen exactly when it holds a
     * `0` against [NO_SCREEN] ([org.example.project.scheduler.model.Task.onScreen]); left un-migrated, every
     * task in an existing account would have carried its `0` under a name nothing asks about any more and
     * every one of them would have read as off-screen — free to be scheduled inside the no-screen periods
     * that were keeping them out.
     */
    fun migrateStoredKind(stored: String, isSleep: Boolean = false): String =
        when (normalize(stored)) {
            LEGACY_NO_TASK -> if (isSleep) SLEEP else INACTIVITY
            LEGACY_NO_SCREEN -> NO_SCREEN
            LEGACY_FAKE_NO_COMPUTER -> NOT_ON_A_COMPUTER
            LEGACY_FAKE_NO_PHONE -> NOT_ON_A_PHONE
            else -> normalize(stored)
        }

    /**
     * A stored period title healed onto [periodTitle]'s current wording: the two "I'm away" kinds were titled "Fake no
     * computer unlocked" / "Fake no phone unlocked" until 2026-09-30. Any other title is the user's and kept as is.
     */
    fun migrateStoredTitle(stored: String): String =
        when (stored) {
            "Fake no computer unlocked" -> periodTitle(NOT_ON_A_COMPUTER)
            "Fake no phone unlocked" -> periodTitle(NOT_ON_A_PHONE)
            // (until 2026-12-27, as a period the user laid and as the break of the rules)
            "Away from screen and moving" -> periodTitle(BREAK_5MIN)
            "away from screen and moving" -> SchedulerDomain.DEFAULT_SCREEN_BREAKS.single().title
            else -> stored
        }

    /** [NOT_ON_A_COMPUTER]'s stored name until its rename on 2026-09-30. */
    private const val LEGACY_FAKE_NO_COMPUTER: String = "fake no computer unlocked"

    /** [NOT_ON_A_PHONE]'s stored name until its rename on 2026-09-30. */
    private const val LEGACY_FAKE_NO_PHONE: String = "fake no phone unlocked"

    /** The README's one grey kind, split into [INACTIVITY] and [SLEEP] on 2026-09-12. */
    private const val LEGACY_NO_TASK: String = "no task allowed"

    /** [NO_SCREEN]'s stored name until 2026-09-12. */
    private const val LEGACY_NO_SCREEN: String = "no on-screen task"

    /**
     * The resilience a task that was never told about [kind] has to it: `0` for the kinds that accept nobody by their own names
     * ([INACTIVITY], [SLEEP]) and for one the user defined, until its edit window says otherwise ("adding a period adds it to
     * every task with the default value 0").
     *
     * `1` for those that say something about a SCREEN rather than about the timeline being empty: [NO_SCREEN],
     * because an on-screen task is exactly a `0` against it
     * ([org.example.project.scheduler.model.Task.DEFAULT_RESILIENCE]) and its default has to be the *other*
     * answer or an off-screen task would be the one that has to say so; the one-sided layer kinds,
     * because one locked screen is not "no screen" — what restricts there is their OVERLAP, which is a
     * [NO_SCREEN] stretch and is answered as one ([SchedulerDomain.assertedNoScreenRanges]); and [LOOKING_AWAY] and
     * the breaks, which restrict by the [NO_SCREEN] they bring; and [SCREEN_ON]. `0` for [BEFORE_BED]: *"T → no "relaxing without screen""*, a default
     * constraint of each task, which may be given more. [NO_BREAK] refuses breaks, not tasks.
     */
    fun defaultResilience(kind: String): Double =
        if (isLayerKind(kind) || kind in LOOKS_AWAY || kind == NO_BREAK || kind in DERIVED_KINDS || refusedTaskOf(kind) != null || namesTasks(kind) || isBreakMark(kind)) 1.0 else 0.0

    /** The kinds that turn away only who needs the eyes. */
    private val LOOKS_AWAY = setOf(LOOKING_AWAY, BREAK_20S, BREAK_5MIN, BREAK_15MIN)

    /**
     * **The style a kind has until the account says otherwise** — its drawing ([PeriodKindStyle]). The account's
     * overrides live in [org.example.project.scheduler.state.SchedulerState.periodKindStyles] and are read through
     * [PeriodKindConfig], never beside it. What a kind carries with it is a combination rule
     * ([DEFAULT_COMBINATIONS]).
     *
     * Inactivity, sleep, "no screen" and "before bed" wear NO drawing by default (user rule 2026-10-02): their label
     * (and outline, when authored) says it, and the account may still choose a pattern for any of them. The layer
     * kinds' drawings are pairwise distinct, so they can overlap and still be told apart. A kind the account defines gets the least-used drawing when it is added
     * (`SchedulerReducer`'s `reduceAddPeriodKind`); [PeriodDrawing.Crosses] is only the fallback for a payload
     * that never stored one.
     */
    /**
     * The leads of a kind's notices as stored ([PeriodKindStyle.notices]): each at least a second, whole seconds, each
     * once, in the order the user gave them — never re-sorted, which would move the fields under the hand typing one.
     */
    fun normalizedNotices(leads: List<Long>): List<Long> =
        leads.map { it / 1_000L * 1_000L }.filter { it >= 1_000L }.distinct()

    fun defaultStyle(kind: String): PeriodKindStyle =
        when (kind) {
            // User rule 2026-10-15: "By default, the 'hour before bed' period sends a notification 20min before and
            // 1min before."
            BEFORE_BED -> PeriodKindStyle(PeriodDrawing.None, notices = listOf(20 * 60_000L, 60_000L))
            INACTIVITY, SLEEP, NO_SCREEN, LOOKING_AWAY, NO_BREAK, SCREEN_ON -> PeriodKindStyle(PeriodDrawing.None)
            COMPUTER -> PeriodKindStyle(PeriodDrawing.RisingObliques)
            PHONE -> PeriodKindStyle(PeriodDrawing.FallingObliques)
            NO_COMPUTER_UNLOCKED, NO_PHONE_UNLOCKED, NOT_ON_A_COMPUTER, NOT_ON_A_PHONE -> PeriodKindStyle(PeriodDrawing.None)
            // Drawn as the grey family the breaks belong to.
            BREAK_20S -> PeriodKindStyle(PeriodDrawing.VerticalLines)
            // User rule 2026-10-16: the notification at the start of a 5 and a 15 minute break tells the timeline.
            // "Default warning messages" (`default constraints and optimization goals.md`, 2026-12-30): "\"eye rest and moving\" has a
            // warning 30 seconds beforehand".
            BREAK_5MIN, BREAK_15MIN -> PeriodKindStyle(PeriodDrawing.VerticalLines, notices = listOf(30_000L), tellsTimeline = true, guidesBlinks = true)
            else -> PeriodKindStyle(PeriodDrawing.Crosses)
        }

    /**
     * Whether [kind] is, **by its own name**, a sentence about SCREENS — [NO_SCREEN] and the two one-sided
     * layer kinds — as opposed to one that merely carries such a period as a companion.
     *
     * The difference matters wherever the question is what the period IS rather than what comes with it: its
     * default resilience ([defaultResilience]), the calendar paint of a drawn period (it does not cover the
     * past), and which periods unify ([SchedulerDomain.unifyNoScreenPeriods]).
     */
    fun isLayerKind(kind: String): Boolean = kind == NO_SCREEN || kind in LAYER_KINDS

    /**
     * The kinds that state a calendar LAYER: per [SchedulerDomain.ActivityLayer], the real one ([layerKind]) and the
     * fake one ([fakeLayerKind]).
     */
    val LAYER_KINDS: Set<String> =
        setOf(NO_COMPUTER_UNLOCKED, NO_PHONE_UNLOCKED, NOT_ON_A_COMPUTER, NOT_ON_A_PHONE)

    /** The kind that states [layer] was FAKED — its device unlocked, the user saying nobody is at it. */
    fun fakeLayerKind(layer: SchedulerDomain.ActivityLayer): String =
        when (layer) {
            SchedulerDomain.ActivityLayer.NoComputerUnlocked -> NOT_ON_A_COMPUTER
            SchedulerDomain.ActivityLayer.NoPhoneUnlocked -> NOT_ON_A_PHONE
        }

    /** The kind that states [layer] — the one tie between a layer hatch and a restrictive period. */
    fun layerKind(layer: SchedulerDomain.ActivityLayer): String =
        when (layer) {
            SchedulerDomain.ActivityLayer.NoComputerUnlocked -> NO_COMPUTER_UNLOCKED
            SchedulerDomain.ActivityLayer.NoPhoneUnlocked -> NO_PHONE_UNLOCKED
        }

    /**
     * Whether a task may be given a resilience to [kind] **at all**.
     *
     * [INACTIVITY] is the one it may not: *""Inactivity" is where there is no task"*, so its multiplier is `0` for everybody,
     * whatever a resilience map holds ([resilienceFor]). Every other kind is an ordinary editable value, [SLEEP] and the breaks
     * included.
     */
    fun isResilienceEditable(kind: String): Boolean = kind != INACTIVITY && !namesTasks(kind) && !isRemovalKind(kind)

    /** The kinds no list asks a resilience to: what the devices put on the line, and the former ones that turned nobody away. */
    fun saysNothingOfTasks(kind: String): Boolean = kind in DERIVED_KINDS || kind in LAYER_KINDS || kind == LOOKING_AWAY || kind == NO_BREAK

    /** A resilience is a multiplier in `[0, 1]`; anything outside is healed to the nearest bound. */
    fun clamp(value: Double): Double = if (value.isNaN()) 1.0 else value.coerceIn(0.0, 1.0)

    /**
     * The resilience of a task carrying [overrides] to [kind] — an override if it has one, else
     * [defaultResilience]. The single reading of a resilience map in the whole app: the plan layer, the fill,
     * the calendar and the edit window all ask through here, so none of them can invent a different default.
     */
    fun resilienceFor(overrides: Map<String, Double>, kind: String, taskId: TaskId? = null): Double {
        // "x -> no B": B alone is refused ([noTaskKind]); a caller that names no task asks for the others.
        refusedTaskOf(kind)?.let { return if (it == taskId?.value) 0.0 else 1.0 }
        if (refusedPeriodOf(kind) != null || namesTasks(kind)) return 1.0
        // "Allows no task": an override a payload holds for it (the editor never wrote one) is not honoured.
        return if (!isResilienceEditable(kind)) 0.0 else overrides[kind]?.let { clamp(it) } ?: defaultResilience(kind)
    }

    /**
     * The product of every covering kind's resilience — `side-dev/scheduler.py` `Environment.multiplier`.
     * Overlapping periods MULTIPLY, so the strictest of them still forbids ("Multiple restrictive periods can
     * appear at a given time t").
     */
    fun multiplier(overrides: Map<String, Double>, kinds: Collection<String>, taskId: TaskId? = null): Double {
        var m = 1.0
        for (kind in kinds) {
            m *= resilienceFor(overrides, kind, taskId)
            if (m <= 0.0) return 0.0
        }
        return m
    }

    /**
     * Whether a stretch of [kind] has no "exhausting the eyes" by its name: the breaks, "sleep", and [NO_SCREEN], the app's name for
     * it. Not [INACTIVITY]: *"'Inactivity' is where there is no task"*.
     *
     * [BEFORE_BED] and [LOOKING_AWAY] are not of them, and do not need to be: the "no screen" they bring
     * ([PeriodKindConfig.impliedKinds]) is a [NO_SCREEN] period of its own ([SchedulerDomain.companionPeriods]).
     */
    fun coversNoScreen(kind: String): Boolean =
        kind == SLEEP || kind == NO_SCREEN || kind in BREAK_KINDS

    /**
     * **The title a period of [kind] the user lays carries** — the one place a kind becomes a name on the
     * calendar, read by the reducer that lays the period and by the window that offers the kind.
     *
     * The three built-ins keep the names the app has always drawn them under ("No screen", "Inactivity",
     * "Before bed") because a period's title is what the panel label, the hover bubble and the "(untitled)"
     * tombstone rule all read; **a kind the account defined is its own title**, since the user already named
     * it when they defined it and a second name for one object is the drift this funnel exists to prevent.
     */
    fun periodTitle(kind: String): String =
        when (kind) {
            NO_SCREEN -> "No screen"
            // (*"mode "inactivity" → no "task""*)
            INACTIVITY -> "No task"
            SLEEP -> "Sleep"
            BEFORE_BED -> "Relaxing without screen"
            NO_COMPUTER_UNLOCKED -> "No computer unlocked"
            NO_PHONE_UNLOCKED -> "No phone unlocked"
            NOT_ON_A_COMPUTER -> "Not on a computer"
            NOT_ON_A_PHONE -> "Not on a phone"
            LOOKING_AWAY -> "Looking 20 feet away"
            NO_BREAK -> "No break"
            SCREEN_ON -> "Screen on"
            COMPUTER -> "Computer"
            PHONE -> "Phone"
            BREAK_5MIN -> "Eye rest and moving"
            else -> kind
        }

    /**
     * Whether a panel of [kind] carries the legacy [org.example.project.scheduler.model.TaskPanel.noScreen]
     * flag — **true for [NO_SCREEN] and nothing else**.
     *
     * [org.example.project.scheduler.model.TaskPanel.restrictiveKind] is the single reading of a panel's
     * kind and the two flags beside it are legacy; they are still written for the two kinds that HAVE one so
     * that the codec, the three-way merge and
     * [org.example.project.scheduler.domain.SchedulerDomain.unifyNoScreenPeriods] go on answering as they
     * did. A kind with no flag of its own — `before bed`, or one of the account's — writes neither, and
     * everything that matters asks the kind instead. Setting a flag that stands for another kind would be a
     * second, disagreeing statement of what the period is.
     */
    fun legacyNoScreenFlag(kind: String): Boolean = kind == NO_SCREEN

    /**
     * The other half of [legacyNoScreenFlag]: the legacy `inactivity` flag is [INACTIVITY]'s and no other's —
     * [SLEEP] has a legacy flag of its own (`sleep`), which is what tells the two halves of the README's old
     * `no task allowed` apart in a payload ([migrateStoredKind]).
     */
    fun legacyInactivityFlag(kind: String): Boolean = kind == INACTIVITY

    /** Whether [kind] is one of the marks `SchedulerDomain.breakEnvironment` lays for the break machine alone. */
    fun isBreakMark(kind: String): Boolean =
        kind == EYES_REST || kind == EYES_LESS || kind.startsWith(BREAK_REFUSED_PREFIX) || kind.startsWith(BREAK_PLACED_PREFIX) || kind.startsWith(BREAK_REMOVED_PREFIX) ||
            kind.startsWith(BREAK_FILLED_PREFIX) || kind.startsWith(BREAK_PAUSED_PREFIX) || kind.startsWith(BREAK_NOT_FROM_PREFIX) || kind.startsWith(BREAK_KEEPS_PREFIX)

    /** A user-defined kind is any that is not one of the two the README names. Blank names are refused. */
    fun isUserDefined(kind: String): Boolean = kind.isNotBlank() && kind !in BUILT_IN && kind !in BREAK_KINDS && !isRemovalKind(kind) && !namesTasks(kind) && !isBreakMark(kind)

    /** Trim + collapse whitespace, so "  deep   work " and "deep work" are one kind and not two. */
    fun normalize(raw: String): String = if (isNormal(raw)) raw else raw.trim().split(WHITESPACE).filter { it.isNotEmpty() }.joinToString(" ")

    /**
     * Already what [normalize] returns: no whitespace at either end, none but single spaces inside. Nearly every kind
     * read is, and [TaskPanel.restrictiveKind] reads one per access — a regex split there was 13 % of a week's drawing
     * (2026-12-11).
     */
    private fun isNormal(raw: String): Boolean {
        if (raw.isEmpty()) return true
        if (raw.first().isWhitespace() || raw.last().isWhitespace()) return false
        var previousSpace = false
        for (c in raw) {
            if (c == ' ') {
                if (previousSpace) return false
                previousSpace = true
            } else {
                if (c.isWhitespace()) return false
                previousSpace = false
            }
        }
        return true
    }

    private val WHITESPACE = Regex("""\s+""")
}
