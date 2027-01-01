package com.razor.drive.ui.map

import com.razor.drive.FakeSavedPlacesRepository
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.PlaceShortcut
import com.razor.drive.testPlace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SavedPlacesViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun saveMoveAndClearHome_persistsEachChangeInTheSavedFlow() = runTest(dispatcher) {
        val repository = FakeSavedPlacesRepository()
        val viewModel = SavedPlacesViewModel(repository)
        backgroundScope.launch { viewModel.savedPlaces.collect {} }

        val firstHome = testPlace(id = "home-1", coordinate = GeoPoint(37.71, -122.43))
        viewModel.onShortcutChanged(PlaceShortcut.HOME, firstHome)
        runCurrent()
        assertEquals(firstHome, viewModel.savedPlaces.value.home)

        val movedHome = testPlace(id = "home-2", coordinate = GeoPoint(37.75, -122.45))
        viewModel.onShortcutChanged(PlaceShortcut.HOME, movedHome)
        runCurrent()
        assertEquals(movedHome, viewModel.savedPlaces.value.home)

        viewModel.onShortcutChanged(PlaceShortcut.HOME, null)
        runCurrent()
        assertNull(viewModel.savedPlaces.value.home)
    }

    @Test
    fun savingWork_doesNotChangeHome() = runTest(dispatcher) {
        val home = testPlace(id = "home")
        val repository = FakeSavedPlacesRepository()
        repository.savedPlaces.value = repository.savedPlaces.value.copy(home = home)
        val viewModel = SavedPlacesViewModel(repository)
        backgroundScope.launch { viewModel.savedPlaces.collect {} }

        val work = testPlace(id = "work", coordinate = GeoPoint(37.79, -122.40))
        viewModel.onShortcutChanged(PlaceShortcut.WORK, work)
        runCurrent()

        assertEquals(home, viewModel.savedPlaces.value.home)
        assertEquals(work, viewModel.savedPlaces.value.work)
    }
}
