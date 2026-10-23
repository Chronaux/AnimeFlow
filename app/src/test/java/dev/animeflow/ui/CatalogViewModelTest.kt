package dev.animeflow.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import dev.animeflow.data.AniListRepository
import dev.animeflow.diagnostics.LoadingMetrics
import dev.animeflow.ui.state.CatalogViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CatalogViewModelTest {
    private fun response(id: Int, hasNext: Boolean = true) = JSONObject("""
        {"data":{"Page":{"pageInfo":{"hasNextPage":$hasNext},"media":[
          {"id":$id,"title":{"english":"Title $id","romaji":"Title $id"},"genres":[]}
        ]}}}
    """)
    @Test fun changingQueryCancelsOldResultAndPersistsFilters() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val models = ViewModelStore()
        try {
            val saved = SavedStateHandle()
            val repo = AniListRepository(ioDispatcher = dispatcher, request = { payload ->
                val query = payload.optJSONObject("variables")?.optString("search").orEmpty()
                if (query == "old") { delay(5000); response(1) } else response(2)
            })
            val vm = CatalogViewModel(saved, repo, true, LoadingMetrics({ testScheduler.currentTime }, { _, _ -> }))
            models.put("catalog", vm)
            vm.filters { it.copy(query = "old") }
            advanceTimeBy(400); runCurrent()
            vm.filters { it.copy(query = "new", genreLabel = "Action") }
            advanceUntilIdle()
            assertEquals(listOf(2), vm.state.value.anime.map { it.id })
            assertEquals("new", saved.get<String>("query"))
            assertEquals("Action", saved.get<String>("genre"))
            assertFalse(vm.state.value.pending)
        } finally { models.clear(); Dispatchers.resetMain() }
    }
    @Test fun failedNextPageRetriesSamePageAndDoesNotDuplicateItems() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val models = ViewModelStore()
        try {
            var attempts = 0
            val repo = AniListRepository(ioDispatcher = dispatcher, request = { payload ->
                if (payload.getString("query").contains("Page(page: 2,")) {
                    attempts++
                    if (attempts == 1) error("temporary failure")
                    response(2, false)
                } else response(1)
            })
            val vm = CatalogViewModel(SavedStateHandle(), repo, false, LoadingMetrics({ testScheduler.currentTime }, { _, _ -> }))
            models.put("catalog", vm)
            advanceUntilIdle()
            assertFalse("Initial load must finish on the controlled scheduler", vm.state.value.pending)
            assertEquals(listOf(1), vm.state.value.anime.map { it.id })
            vm.loadMore(); advanceUntilIdle()
            assertTrue(vm.state.value.moreError)
            assertEquals(1, vm.state.value.page)
            vm.loadMore(); vm.loadMore(); advanceUntilIdle()
            assertEquals(2, attempts)
            assertEquals(listOf(1, 2), vm.state.value.anime.map { it.id })
            assertEquals(2, vm.state.value.page)
            assertFalse(vm.state.value.canLoadMore)
        } finally { models.clear(); Dispatchers.resetMain() }
    }
}
