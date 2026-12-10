package io.github.alalkipgen.autoflow.ui.di

import io.github.alalkipgen.autoflow.ai.registry.aiModule
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.ui.export.ExportModel
import io.github.alalkipgen.autoflow.ui.fakeAiModule
import io.github.alalkipgen.autoflow.ui.fakePlatformModule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Closing the app graph ends every model's coroutines, so nothing resumes on `Dispatchers.Main` after `stopKoin()`. */
@OptIn(ExperimentalCoroutinesApi::class)
class UiScopesTest {
    @BeforeTest fun dispatcher() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @AfterTest fun resetDispatcher() { Dispatchers.resetMain() }

    @Test fun closingTheAppGraphCancelsEveryModelScope() {
        val koin = startKoin { modules(fakePlatformModule(InMemoryFileSystem()), uiModule, aiModule, fakeAiModule()) }.koin
        val scopes = koin.get<UiScopes>()
        val main = scopes.main()
        val background = scopes.background()
        var resumed = false
        val waiting = main.launch { delay(60_000); resumed = true }
        koin.get<ExportModel>() // a model the graph makes, its start-up refresh still waiting
        stopKoin()
        assertTrue(waiting.isCancelled, "a model's waiting coroutine ends with the graph")
        assertFalse(main.isActive)
        assertFalse(background.isActive)
        assertFalse(resumed)
        assertFalse(scopes.main().isActive, "a scope asked for after the graph closed starts cancelled")
    }

    @Test fun oneModelEndingItsScopeLeavesTheOthersRunning() {
        val scopes = UiScopes()
        val one = scopes.main()
        val other = scopes.main()
        one.cancel()
        assertTrue(other.isActive)
        scopes.close()
        assertFalse(other.isActive)
    }
}
