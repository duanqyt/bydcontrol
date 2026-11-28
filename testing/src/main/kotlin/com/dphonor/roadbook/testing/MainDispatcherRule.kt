package com.dphonor.roadbook.testing

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/**
 * JUnit4 rule that swaps [Dispatchers.Main] for a [StandardTestDispatcher] while a test runs
 * and restores the original dispatcher afterwards.
 *
 * Work posted to the main dispatcher is queued, never executed eagerly. Pass [testDispatcher]
 * to `runTest` so the test body and the main dispatcher share one scheduler:
 *
 * ```
 * @get:Rule
 * val mainDispatcherRule = MainDispatcherRule()
 *
 * @Test
 * fun loadsVehicle() = runTest(mainDispatcherRule.testDispatcher) {
 *     launch(Dispatchers.Main) { viewModel.load() }
 *     advanceUntilIdle()
 * }
 * ```
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
    val testDispatcher: TestDispatcher = StandardTestDispatcher(),
) : TestWatcher() {

    override fun starting(description: Description) {
        Dispatchers.setMain(testDispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}
