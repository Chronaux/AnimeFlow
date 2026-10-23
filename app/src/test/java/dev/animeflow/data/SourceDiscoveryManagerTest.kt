package dev.animeflow.data

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class SourceDiscoveryManagerTest {
    private fun anime(id: Int): Anime = Anime(
        id, "Anime $id", "Anime $id", "Anime $id", "", "", "",
        2026, 85, 12, emptyList()
    )
    private fun show(id: Int) = ProviderTitle("anime-$id", "Anime $id", "", 2026, 100)

    @Test fun foregroundReusesBackgroundDiscoveryAndReceivesProgressiveResult() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val requests = AtomicInteger(0)
        val manager = SourceDiscoveryManager(discover = { item, publish ->
            requests.incrementAndGet()
            publish(show(item.id))
            started.complete(Unit)
            finish.await()
        })
        try {
            manager.setBrowsing(true)
            manager.prefetch(listOf(anime(1)))
            withTimeout(4000) { started.await() }
            assertEquals(1, manager.observe(1).value.shows.size)
            manager.open(anime(1))
            assertEquals(1, requests.get())
            finish.complete(Unit)
            val state = withTimeout(4000) {
                manager.observe(1).first { !it.loading && it.checkedAt > 0 }
            }
            assertEquals(listOf("anime-1"), state.shows.map { it.slug })
            assertEquals(1, requests.get())
        } finally { manager.close() }
    }

    @Test fun clickPreemptsQueuedBackgroundTitle() = runBlocking {
        val entered = AtomicInteger(0)
        val blocking = CompletableDeferred<Unit>()
        val thirdStarted = CompletableDeferred<Unit>()
        val manager = SourceDiscoveryManager(discover = { item, publish ->
            entered.incrementAndGet()
            if (item.id != 3) blocking.await()
            publish(show(item.id))
            if (item.id == 3) thirdStarted.complete(Unit)
        })
        try {
            manager.setBrowsing(true)
            manager.prefetch(listOf(anime(1), anime(2), anime(3)))
            withTimeout(4000) {
                while (entered.get() < 2) delay(10)
            }
            manager.open(anime(3))
            withTimeout(4000) { thirdStarted.await() }
            assertEquals("anime-3", manager.observe(3).value.shows.single().slug)
            blocking.complete(Unit)
            Unit
        } finally { manager.close() }
    }

    @Test fun meteredConnectionLimitsWarmQueueToOneTitle() = runBlocking {
        val finished = CompletableDeferred<Unit>()
        val calls = AtomicInteger(0)
        val manager = SourceDiscoveryManager(discover = { _, callback ->
            calls.incrementAndGet()
            callback(show(1))
            finished.complete(Unit)
        }, isMetered = { true })
        try {
            manager.setBrowsing(true)
            manager.prefetch(listOf(anime(1), anime(2), anime(3)))
            withTimeout(4000) { finished.await() }
            delay(70)
            assertEquals(1, calls.get())
            assertEquals(emptyList<ProviderTitle>(), manager.observe(2).value.shows)
        } finally { manager.close() }
    }
}
