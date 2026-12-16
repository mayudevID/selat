package com.ppm.selat.home

import androidx.lifecycle.ViewModelStore
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import com.ppm.selat.MainDispatcherRule
import com.ppm.selat.core.domain.model.AuthenticationState
import com.ppm.selat.core.domain.model.CarCatalogFilter
import com.ppm.selat.core.domain.model.CarCatalogItem
import com.ppm.selat.core.domain.model.CarCatalogPage
import com.ppm.selat.core.domain.model.CatalogCarImage
import com.ppm.selat.core.domain.model.CatalogManufacturer
import com.ppm.selat.core.domain.model.RentalLocation
import com.ppm.selat.core.domain.model.UserData
import com.ppm.selat.core.domain.repository.ICarCatalogRepository
import com.ppm.selat.core.domain.result.AppError
import com.ppm.selat.core.domain.result.Resource
import com.ppm.selat.core.domain.usecase.AuthUseCase
import com.ppm.selat.core.domain.usecase.CarCatalogUseCase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.mockito.Mockito
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.ExperimentalCoroutinesApi

@OptIn(ExperimentalCoroutinesApi::class)
class CatalogHomeViewModelTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()
    @get:Rule val instantTaskExecutor = InstantTaskExecutorRule()
    private val stores = mutableListOf<ViewModelStore>()

    @After fun clearViewModels() { stores.forEach(ViewModelStore::clear) }

    @Test fun `initial state is loading then successful response populates cars`() = runTest(mainDispatcher.dispatcher) {
        val repo = FakeCatalogRepository().apply { carHandler = { flowOf(Resource.Loading(), Resource.Success(CarCatalogPage(listOf(car(1)), null))) } }
        val vm = viewModel(repo)
        assertTrue(vm.carsState.value is Resource.Loading)
        vm.search(CarCatalogFilter(), debounce = false)
        runCurrent()
        assertEquals(listOf("car-1"), successfulCars(vm).map { it.id })
    }

    @Test fun `empty catalog is a successful empty state`() = runTest(mainDispatcher.dispatcher) {
        val vm = viewModel(FakeCatalogRepository().apply {
            carHandler = { flowOf(Resource.Success(CarCatalogPage(emptyList(), null))) }
        })
        vm.search(CarCatalogFilter(), false)
        runCurrent()
        assertTrue(successfulCars(vm).isEmpty())
    }

    @Test fun `initial failure retains error and retry can succeed`() = runTest(mainDispatcher.dispatcher) {
        var calls = 0
        val repo = FakeCatalogRepository().apply {
            carHandler = {
                calls++
                if (calls == 1) flowOf(Resource.Error("offline", error = AppError.NetworkUnavailable))
                else flowOf(Resource.Success(CarCatalogPage(listOf(car(2)), null)))
            }
        }
        val vm = viewModel(repo)
        vm.search(CarCatalogFilter(), false)
        runCurrent()
        assertTrue(vm.carsState.value is Resource.Error)
        vm.search(CarCatalogFilter(), false)
        runCurrent()
        assertEquals(listOf("car-2"), successfulCars(vm).map { it.id })
        assertEquals(2, calls)
    }

    @Test fun `refresh reloads the selected filter from the first page`() = runTest(mainDispatcher.dispatcher) {
        val repo = FakeCatalogRepository().apply {
            carHandler = { request -> flowOf(Resource.Success(CarCatalogPage(
                if (request.offset == 0) listOf(car(1)) else listOf(car(2)),
                if (request.offset == 0) 20 else null,
            ))) }
        }
        val vm = viewModel(repo)
        val filter = CarCatalogFilter(query = "toyota", manufacturerId = MANUFACTURER.id, vehicleType = "suv")
        vm.search(filter, debounce = false)
        runCurrent()
        vm.loadMore()
        runCurrent()
        vm.refresh()
        runCurrent()

        assertEquals(listOf(filter, filter, filter), repo.carRequests.map { it.filter })
        assertEquals(listOf(0, 20, 0), repo.carRequests.map { it.offset })
    }

    @Test fun `search is debounced for 300 milliseconds`() = runTest(mainDispatcher.dispatcher) {
        val repo = FakeCatalogRepository()
        val vm = viewModel(repo)
        vm.search(CarCatalogFilter(query = "toy"))
        advanceTimeBy(299)
        runCurrent()
        assertTrue(repo.carRequests.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals("toy", repo.carRequests.single().filter.query)
    }

    @Test fun `rapid input cancels old debounce and only requests latest query`() = runTest(mainDispatcher.dispatcher) {
        val repo = FakeCatalogRepository()
        val vm = viewModel(repo)
        vm.search(CarCatalogFilter(query = "t"))
        advanceTimeBy(200)
        vm.search(CarCatalogFilter(query = "toyota"))
        advanceTimeBy(299)
        runCurrent()
        assertTrue(repo.carRequests.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf("toyota"), repo.carRequests.map { it.filter.query })
    }

    @Test fun `previous request is cancelled and a late stale response cannot replace new results`() = runTest(mainDispatcher.dispatcher) {
        val releaseOld = CompletableDeferred<Unit>()
        val oldCancelled = AtomicBoolean(false)
        val repo = FakeCatalogRepository().apply {
            carHandler = { request ->
                if (request.filter.query == "old") flow {
                    try {
                        emit(Resource.Loading())
                        withContext(NonCancellable) { releaseOld.await() }
                        emit(Resource.Success(CarCatalogPage(listOf(car(1)), null)))
                    } finally { oldCancelled.set(true) }
                } else flowOf(Resource.Success(CarCatalogPage(listOf(car(2)), null)))
            }
        }
        val vm = viewModel(repo)
        vm.search(CarCatalogFilter(query = "old"), false)
        runCurrent()
        vm.search(CarCatalogFilter(query = "new"), false)
        runCurrent()
        releaseOld.complete(Unit)
        runCurrent()
        assertTrue(oldCancelled.get())
        assertEquals(listOf("car-2"), successfulCars(vm).map { it.id })
    }

    @Test fun `empty query clearing invalidates prior result`() = runTest(mainDispatcher.dispatcher) {
        val vm = viewModel(FakeCatalogRepository().apply {
            carHandler = { flowOf(Resource.Success(CarCatalogPage(listOf(car(3)), null))) }
        })
        vm.search(CarCatalogFilter(query = "car"), false)
        runCurrent()
        vm.clearResults()
        assertTrue(successfulCars(vm).isEmpty())
        assertNull((vm.carsState.value as Resource.Success).data?.nextOffset)
    }

    @Test fun `combined filters are preserved and All selection is represented by nulls`() = runTest(mainDispatcher.dispatcher) {
        val repo = FakeCatalogRepository()
        val vm = viewModel(repo)
        val combined = CarCatalogFilter("avanza", MANUFACTURER.id, "suv")
        vm.search(combined, false)
        runCurrent()
        assertEquals(combined, repo.carRequests.last().filter)
        val all = CarCatalogFilter("", null, null)
        vm.search(all, false)
        runCurrent()
        assertEquals(all, repo.carRequests.last().filter)
    }

    @Test fun `manufacturer only vehicle type only and explicit filter reset are preserved`() = runTest(mainDispatcher.dispatcher) {
        val repo = FakeCatalogRepository()
        val vm = viewModel(repo)
        val byManufacturer = CarCatalogFilter(manufacturerId = MANUFACTURER.id)
        val byType = CarCatalogFilter(vehicleType = "sedan")
        vm.search(byManufacturer, false)
        runCurrent()
        vm.search(byType, false)
        runCurrent()
        vm.search(CarCatalogFilter(), false)
        runCurrent()

        assertEquals(listOf(byManufacturer, byType, CarCatalogFilter()), repo.carRequests.map { it.filter })
    }

    @Test fun `filter options load independently of current result page`() = runTest(mainDispatcher.dispatcher) {
        val repo = FakeCatalogRepository().apply {
            manufacturerRows = listOf(MANUFACTURER)
            typeRows = listOf("sedan", "suv")
            carHandler = { flowOf(Resource.Success(CarCatalogPage(listOf(car(4)), null))) }
        }
        val vm = viewModel(repo)
        vm.search(CarCatalogFilter(query = "only-one"), false)
        vm.loadManufacturers()
        vm.loadVehicleTypes()
        runCurrent()
        assertEquals(listOf(MANUFACTURER), (vm.manufacturerState.value as Resource.Success).data)
        assertEquals(listOf("sedan", "suv"), (vm.vehicleTypeState.value as Resource.Success).data)
        assertEquals(CarCatalogFilter(query = "only-one"), repo.carRequests.single().filter)
    }

    @Test fun `pagination appends dataset larger than first page and removes duplicate vehicles`() = runTest(mainDispatcher.dispatcher) {
        val first = (0 until 20).map(::car)
        val second = (15 until 35).map(::car)
        val repo = FakeCatalogRepository().apply {
            carHandler = { request -> when (request.offset) {
                0 -> flowOf(Resource.Success(CarCatalogPage(first, 20)))
                20 -> flowOf(Resource.Success(CarCatalogPage(second, 40)))
                else -> flowOf(Resource.Success(CarCatalogPage(emptyList(), null)))
            } }
        }
        val vm = viewModel(repo)
        vm.search(CarCatalogFilter(), false)
        runCurrent()
        assertEquals(20, successfulCars(vm).size)
        vm.loadMore()
        runCurrent()
        assertEquals(20, repo.carRequests.last().offset)
        assertEquals(35, successfulCars(vm).size)
    }

    @Test fun `pagination failure preserves accumulated cars and retry uses failed offset`() = runTest(mainDispatcher.dispatcher) {
        var pageCalls = 0
        val first = (0 until 25).map(::car)
        val repo = FakeCatalogRepository().apply {
            carHandler = { request -> when (request.offset) {
                0 -> flowOf(Resource.Success(CarCatalogPage(first, 20)))
                else -> {
                    pageCalls++
                    if (pageCalls == 1) flowOf(Resource.Error("page failed", error = AppError.NetworkUnavailable))
                    else flowOf(Resource.Success(CarCatalogPage((20 until 30).map(::car), null)))
                }
            } }
        }
        val vm = viewModel(repo)
        vm.search(CarCatalogFilter(), false)
        runCurrent()
        vm.loadMore()
        runCurrent()
        assertEquals(25, successfulCars(vm).size)
        assertEquals("page failed", vm.paginationErrorState.value)
        assertFalse(vm.paginationLoadingState.value)
        vm.retryLoadMore()
        runCurrent()
        assertEquals(listOf(0, 20, 20), repo.carRequests.map { it.offset })
        assertEquals(30, successfulCars(vm).size)
        assertNull(vm.paginationErrorState.value)
    }

    @Test fun `concurrent load more calls issue one request and expose loading footer state`() = runTest(mainDispatcher.dispatcher) {
        val append = CompletableDeferred<Unit>()
        val repo = FakeCatalogRepository().apply {
            carHandler = { request -> if (request.offset == 0) {
                flowOf(Resource.Success(CarCatalogPage((0 until 20).map(::car), 20)))
            } else flow {
                emit(Resource.Loading())
                append.await()
                emit(Resource.Success(CarCatalogPage((20 until 21).map(::car), null)))
            } }
        }
        val vm = viewModel(repo)
        vm.search(CarCatalogFilter(), false)
        runCurrent()
        vm.loadMore()
        vm.loadMore()
        runCurrent()
        assertTrue(vm.paginationLoadingState.value)
        assertEquals(2, repo.carRequests.size)
        append.complete(Unit)
        runCurrent()
        assertFalse(vm.paginationLoadingState.value)
    }

    @Test fun `last page has no further load request`() = runTest(mainDispatcher.dispatcher) {
        val vm = viewModel(FakeCatalogRepository().apply {
            carHandler = { flowOf(Resource.Success(CarCatalogPage(listOf(car(1)), null))) }
        })
        vm.search(CarCatalogFilter(), false)
        runCurrent()
        vm.loadMore()
        runCurrent()
        assertEquals(1, vm.carsState.value.let { (it as Resource.Success).data?.items?.size })
    }

    @Test fun `filter change cancels pending pagination and rejects its stale page`() = runTest(mainDispatcher.dispatcher) {
        val releaseAppend = CompletableDeferred<Unit>()
        val repo = FakeCatalogRepository().apply {
            carHandler = { request -> when {
                request.offset == 0 && request.filter.query == "old" -> flowOf(Resource.Success(CarCatalogPage((0 until 20).map(::car), 20)))
                request.offset == 20 -> flow {
                    withContext(NonCancellable) { releaseAppend.await() }
                    emit(Resource.Success(CarCatalogPage(listOf(car(50)), null)))
                }
                else -> flowOf(Resource.Success(CarCatalogPage(listOf(car(99)), null)))
            } }
        }
        val vm = viewModel(repo)
        vm.search(CarCatalogFilter(query = "old"), false)
        runCurrent()
        vm.loadMore()
        runCurrent()
        vm.search(CarCatalogFilter(query = "new"), false)
        runCurrent()
        releaseAppend.complete(Unit)
        runCurrent()
        assertEquals(listOf("car-99"), successfulCars(vm).map { it.id })
        assertFalse(vm.paginationLoadingState.value)
    }

    @Test fun `clearing view model cancels pagination and cleans footer loading state`() = runTest(mainDispatcher.dispatcher) {
        val cancelled = AtomicBoolean(false)
        val repo = FakeCatalogRepository().apply {
            carHandler = { request -> if (request.offset == 0) {
                flowOf(Resource.Success(CarCatalogPage((0 until 20).map(::car), 20)))
            } else flow {
                emit(Resource.Loading())
                try { kotlinx.coroutines.awaitCancellation() } finally { cancelled.set(true) }
            } }
        }
        val vm = viewModel(repo)
        vm.search(CarCatalogFilter(), false)
        runCurrent()
        vm.loadMore()
        runCurrent()
        assertTrue(vm.paginationLoadingState.value)

        stores.removeAt(stores.lastIndex).clear()
        runCurrent()
        assertTrue(cancelled.get())
        assertFalse(vm.paginationLoadingState.value)
    }

    private fun viewModel(repo: FakeCatalogRepository): CatalogHomeViewModel {
        val auth = Mockito.mock(AuthUseCase::class.java)
        Mockito.`when`(auth.observeUser()).thenReturn(MutableStateFlow(UserData()))
        Mockito.`when`(auth.observeAuthenticationState()).thenReturn(MutableStateFlow(AuthenticationState.Initializing))
        val vm = CatalogHomeViewModel(auth, CarCatalogUseCase(repo))
        stores += ViewModelStore().apply { put("catalog", vm) }
        return vm
    }

    private fun successfulCars(vm: CatalogHomeViewModel) =
        (vm.carsState.value as Resource.Success).data?.items.orEmpty()

    private data class Request(val filter: CarCatalogFilter, val offset: Int, val pageSize: Int)

    private class FakeCatalogRepository : ICarCatalogRepository {
        val carRequests = mutableListOf<Request>()
        var manufacturerRows = emptyList<CatalogManufacturer>()
        var typeRows = emptyList<String>()
        var carHandler: suspend (Request) -> Flow<Resource<CarCatalogPage>> = {
            flowOf(Resource.Success(CarCatalogPage(emptyList(), null)))
        }
        override fun getManufacturers(): Flow<Resource<List<CatalogManufacturer>>> = flowOf(Resource.Success(manufacturerRows))
        override fun getVehicleTypes(): Flow<Resource<List<String>>> = flowOf(Resource.Success(typeRows))
        override fun getCars(filter: CarCatalogFilter, offset: Int, pageSize: Int): Flow<Resource<CarCatalogPage>> = flow {
            val request = Request(filter, offset, pageSize)
            carRequests += request
            emitAll(carHandler(request))
        }
        override fun getCar(id: String): Flow<Resource<CarCatalogItem>> = flowOf(Resource.Error("missing"))
        override fun getRentalLocations(): Flow<Resource<List<RentalLocation>>> = flowOf(Resource.Success(emptyList()))
    }

    companion object {
        private val MANUFACTURER = CatalogManufacturer("manufacturer-1", "Toyota", "toyota")
        private fun car(index: Int): CarCatalogItem = CarCatalogItem(
            "car-$index", MANUFACTURER, "Vehicle $index", "suv", null, null, null, 5,
            100_000L, null, emptyList()
        )
    }
}
