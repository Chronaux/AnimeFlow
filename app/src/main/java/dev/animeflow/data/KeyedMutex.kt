package dev.animeflow.data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Share a lock only for identical requests, even when two keys have the same hash.
 * Count queued callers too, and release the entry on cancellation or failure. */
internal class KeyedMutex<K> {
    private class Entry(val mutex: Mutex = Mutex(), var users: Int = 0)
    private val entries = HashMap<K, Entry>()

    suspend fun <T> withLock(key: K, action: suspend () -> T): T {
        val entry = synchronized(entries) {
            entries.getOrPut(key) { Entry() }.also { it.users++ }
        }
        try {
            return entry.mutex.withLock { action() }
        } finally {
            synchronized(entries) {
                if (--entry.users == 0) entries.remove(key)
            }
        }
    }
}
