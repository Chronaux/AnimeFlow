package dev.animeflow.update

import kotlinx.coroutines.delay

internal const val UPDATE_CHECK_INTERVAL_MS = 15 * 60 * 1000L

/** Called by repeatOnLifecycle; cancellation stops polling until the next resume. */
internal suspend fun runForegroundUpdateChecks(check: suspend () -> Unit) {
    while (true) {
        check()
        delay(UPDATE_CHECK_INTERVAL_MS)
    }
}

internal fun shouldOfferUpdate(version: Long, deferredVersion: Long, manual: Boolean): Boolean =
    manual || version > deferredVersion
