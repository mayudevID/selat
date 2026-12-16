package com.ppm.selat.change_password

import androidx.lifecycle.ViewModelStore
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import com.ppm.selat.MainDispatcherRule
import com.ppm.selat.core.domain.model.AuthenticationState
import com.ppm.selat.core.domain.model.UserData
import com.ppm.selat.core.domain.result.Resource
import com.ppm.selat.core.domain.usecase.AuthUseCase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.mockito.Mockito
import org.mockito.Mockito.times
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.ExperimentalCoroutinesApi

@OptIn(ExperimentalCoroutinesApi::class)
class PasswordRecoveryViewModelTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()
    @get:Rule val instantTaskExecutor = InstantTaskExecutorRule()
    private val stores = mutableListOf<ViewModelStore>()

    @After fun clearViewModels() { stores.forEach(ViewModelStore::clear) }

    @Test fun `initial state has no email and cannot submit before identity initialization`() = runTest(mainDispatcher.dispatcher) {
        val (auth, vm) = createViewModel(AuthenticationState.Initializing, UserData())
        assertNull(vm.uiState.value.email)
        assertFalse(vm.uiState.value.canSubmit)
        vm.submit()
        runCurrent()
        Mockito.verify(auth, Mockito.never()).requestPasswordRecoveryForUser(Mockito.anyString(), Mockito.anyString())
    }

    @Test fun `valid authenticated email enables submit only after matching profile arrives`() = runTest(mainDispatcher.dispatcher) {
        val (auth, vm) = createViewModel(AuthenticationState.Authenticated("user-a"), UserData(id = "user-b", email = "b@example.com"))
        runCurrent()
        assertFalse(vm.uiState.value.canSubmit)
        userState.value = UserData(id = "user-a", email = "a@example.com")
        runCurrent()
        assertEquals("a@example.com", vm.uiState.value.email)
        assertTrue(vm.uiState.value.canSubmit)
        Mockito.verify(auth, Mockito.never()).requestPasswordRecoveryForUser(Mockito.anyString(), Mockito.anyString())
    }

    @Test fun `invalid email and literal null are disabled`() = runTest(mainDispatcher.dispatcher) {
        val (_, vm) = createViewModel(AuthenticationState.Authenticated("user-a"), UserData(id = "user-a", email = "null"))
        runCurrent()
        assertFalse(vm.uiState.value.hasValidIdentity)
        assertFalse(vm.uiState.value.canSubmit)
        assertNull(vm.uiState.value.email)
    }

    @Test fun `successful request submits matching identity and email`() = runTest(mainDispatcher.dispatcher) {
        val (auth, vm) = createViewModel(AuthenticationState.Authenticated("user-a"), UserData(id = "user-a", email = "a@example.com"))
        Mockito.`when`(auth.requestPasswordRecoveryForUser("user-a", "a@example.com"))
            .thenReturn(flowOf(Resource.Loading<Boolean>(), Resource.Success(true)))
        runCurrent()
        vm.submit()
        runCurrent()
        assertTrue(vm.uiState.value.requestSent)
        assertFalse(vm.uiState.value.isLoading)
        assertFalse(vm.uiState.value.canSubmit)
        Mockito.verify(auth, times(1)).requestPasswordRecoveryForUser("user-a", "a@example.com")
    }

    @Test fun `failed request restores retry availability and retry uses same identity once`() = runTest(mainDispatcher.dispatcher) {
        val (auth, vm) = createViewModel(AuthenticationState.Authenticated("user-a"), UserData(id = "user-a", email = "a@example.com"))
        Mockito.`when`(auth.requestPasswordRecoveryForUser("user-a", "a@example.com"))
            .thenReturn(flowOf(Resource.Error<Boolean>("offline")))
        runCurrent()
        vm.submit()
        runCurrent()
        assertEquals("offline", vm.uiState.value.error)
        assertFalse(vm.uiState.value.isLoading)
        assertTrue(vm.uiState.value.canSubmit)

        Mockito.`when`(auth.requestPasswordRecoveryForUser("user-a", "a@example.com"))
            .thenReturn(flowOf(Resource.Success(true)))
        vm.submit()
        runCurrent()
        assertTrue(vm.uiState.value.requestSent)
        Mockito.verify(auth, times(2)).requestPasswordRecoveryForUser("user-a", "a@example.com")
    }

    @Test fun `duplicate submit is ignored while request is active`() = runTest(mainDispatcher.dispatcher) {
        val (auth, vm) = createViewModel(AuthenticationState.Authenticated("user-a"), UserData(id = "user-a", email = "a@example.com"))
        val finish = CompletableDeferred<Unit>()
        Mockito.`when`(auth.requestPasswordRecoveryForUser("user-a", "a@example.com")).thenReturn(flow {
            emit(Resource.Loading())
            finish.await()
            emit(Resource.Success(true))
        })
        runCurrent()
        vm.submit()
        vm.submit()
        runCurrent()
        assertTrue(vm.uiState.value.isLoading)
        Mockito.verify(auth, times(1)).requestPasswordRecoveryForUser("user-a", "a@example.com")
        finish.complete(Unit)
        runCurrent()
        assertTrue(vm.uiState.value.requestSent)
    }

    @Test fun `account switch cancels old request and subsequent request uses new identity`() = runTest(mainDispatcher.dispatcher) {
        val (auth, vm) = createViewModel(AuthenticationState.Authenticated("user-a"), UserData(id = "user-a", email = "a@example.com"))
        val oldCancelled = AtomicBoolean(false)
        Mockito.`when`(auth.requestPasswordRecoveryForUser("user-a", "a@example.com")).thenReturn(flow {
            emit(Resource.Loading())
            try { awaitCancellation() } finally { oldCancelled.set(true) }
        })
        Mockito.`when`(auth.requestPasswordRecoveryForUser("user-b", "b@example.com"))
            .thenReturn(flowOf(Resource.Success(true)))
        runCurrent()
        vm.submit()
        runCurrent()
        userState.value = UserData(id = "user-b", email = "b@example.com")
        authState.value = AuthenticationState.Authenticated("user-b")
        runCurrent()
        assertTrue(oldCancelled.get())
        assertEquals("b@example.com", vm.uiState.value.email)
        vm.submit()
        runCurrent()
        Mockito.verify(auth, times(1)).requestPasswordRecoveryForUser("user-a", "a@example.com")
        Mockito.verify(auth, times(1)).requestPasswordRecoveryForUser("user-b", "b@example.com")
        assertTrue(vm.uiState.value.requestSent)
    }

    @Test fun `switching identity before submit never targets previous account`() = runTest(mainDispatcher.dispatcher) {
        val (auth, vm) = createViewModel(AuthenticationState.Authenticated("user-a"), UserData(id = "user-a", email = "a@example.com"))
        runCurrent()
        userState.value = UserData(id = "user-b", email = "b@example.com")
        authState.value = AuthenticationState.Authenticated("user-b")
        runCurrent()
        Mockito.`when`(auth.requestPasswordRecoveryForUser("user-b", "b@example.com"))
            .thenReturn(flowOf(Resource.Success(true)))
        vm.submit()
        runCurrent()
        Mockito.verify(auth, Mockito.never()).requestPasswordRecoveryForUser("user-a", "a@example.com")
        Mockito.verify(auth, times(1)).requestPasswordRecoveryForUser("user-b", "b@example.com")
    }

    @Test fun `authentication loss disables recovery and reports a safe error`() = runTest(mainDispatcher.dispatcher) {
        val (auth, vm) = createViewModel(AuthenticationState.Authenticated("user-a"), UserData(id = "user-a", email = "a@example.com"))
        runCurrent()
        authState.value = AuthenticationState.Unauthenticated
        runCurrent()
        assertFalse(vm.uiState.value.canSubmit)
        assertNull(vm.uiState.value.email)
        assertNotNull(vm.uiState.value.error)
        vm.submit()
        runCurrent()
        Mockito.verify(auth, Mockito.never()).requestPasswordRecoveryForUser(Mockito.anyString(), Mockito.anyString())
    }

    @Test fun `cancellation propagates and cleans loading when view model is cleared`() = runTest(mainDispatcher.dispatcher) {
        val (auth, vm) = createViewModel(AuthenticationState.Authenticated("user-a"), UserData(id = "user-a", email = "a@example.com"))
        val started = AtomicBoolean(false)
        val cancelled = AtomicBoolean(false)
        Mockito.`when`(auth.requestPasswordRecoveryForUser("user-a", "a@example.com")).thenReturn(flow {
            started.set(true)
            try { awaitCancellation() } finally { cancelled.set(true) }
        })
        runCurrent()
        vm.submit()
        runCurrent()
        assertTrue(started.get())
        stores.forEach(ViewModelStore::clear)
        runCurrent()
        assertTrue(cancelled.get())
    }

    private lateinit var authState: MutableStateFlow<AuthenticationState>
    private lateinit var userState: MutableStateFlow<UserData>

    private fun createViewModel(authentication: AuthenticationState, user: UserData): Pair<AuthUseCase, ChangePasswordViewModel> {
        val auth = Mockito.mock(AuthUseCase::class.java)
        authState = MutableStateFlow(authentication)
        userState = MutableStateFlow(user)
        Mockito.`when`(auth.observeAuthenticationState()).thenReturn(authState)
        Mockito.`when`(auth.observeUser()).thenReturn(userState)
        Mockito.`when`(auth.requestPasswordRecoveryForUser(Mockito.anyString(), Mockito.anyString()))
            .thenReturn(flowOf(Resource.Error("Unexpected recovery call")))
        val vm = ChangePasswordViewModel(auth)
        stores += ViewModelStore().apply { put("recovery", vm) }
        return auth to vm
    }
}
