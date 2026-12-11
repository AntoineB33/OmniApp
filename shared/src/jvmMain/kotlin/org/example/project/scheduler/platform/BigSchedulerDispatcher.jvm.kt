package org.example.project.scheduler.platform

import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher

/** Daemon threads at [Thread.MIN_PRIORITY] (Windows: `THREAD_PRIORITY_LOWEST`), made as the steps ask for them. */
actual val bigSchedulerDispatcher: CoroutineDispatcher by lazy {
    Executors.newFixedThreadPool(4) { r -> Thread(r, "big-scheduler").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
        .asCoroutineDispatcher()
}
