package org.example.project.scheduler.platform

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/** No thread priority to ask for here: the default dispatcher. */
actual val bigSchedulerDispatcher: CoroutineDispatcher get() = Dispatchers.Default
