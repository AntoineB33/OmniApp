package org.example.project.scheduler.platform

import kotlinx.coroutines.CoroutineDispatcher

/**
 * Where the big scheduler's steps are computed (`SchedulerEngine.stepDispatcher`): threads of a lower priority than the
 * instantaneous scheduler's, where the platform has threads — so a calendar window's script (R86, under 0.1 s) wins the
 * cores the big scheduler is using at the same time. `Dispatchers.Default` where there is no such thing to ask for.
 */
expect val bigSchedulerDispatcher: CoroutineDispatcher
