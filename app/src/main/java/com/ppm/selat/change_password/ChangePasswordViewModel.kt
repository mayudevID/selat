package com.ppm.selat.change_password

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ppm.selat.core.domain.model.AuthenticationState
import com.ppm.selat.core.domain.result.Resource
import com.ppm.selat.core.domain.usecase.AuthUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class ChangePasswordViewModel(private val authUseCase: AuthUseCase) : ViewModel() {
    private val mutableUiState = MutableStateFlow(PasswordRecoveryUiState())
    val uiState = mutableUiState.asStateFlow()

    private var identityKey: Pair<String, String>? = null
    private var recoveryRequest: Job? = null

    init {
        viewModelScope.launch {
            combine(authUseCase.observeAuthenticationState(), authUseCase.observeUser()) { auth, user ->
                val authenticatedId = (auth as? AuthenticationState.Authenticated)?.userId
                if (authenticatedId != null && user.id == authenticatedId) {
                    val email = user.email?.trim()?.takeIf { com.ppm.selat.core.utils.emailPattern.matcher(it).matches() }
                    email?.let { authenticatedId to it }
                } else null
            }.collect { identity ->
                if (identity == identityKey) return@collect
                val hadIdentity = identityKey != null
                recoveryRequest?.cancel()
                recoveryRequest = null
                identityKey = identity
                mutableUiState.value = PasswordRecoveryUiState(
                    userId = identity?.first,
                    email = identity?.second,
                    error = if (hadIdentity && identity == null) "Sesi pengguna tidak tersedia. Masuk kembali untuk meminta reset password." else null,
                )
            }
        }
    }

    fun submit() {
        val state = mutableUiState.value
        val identity = identityKey ?: return
        if (!state.canSubmit || recoveryRequest?.isActive == true || identity != (state.userId to state.email)) return

        mutableUiState.value = state.copy(isLoading = true, error = null, requestSent = false)
        recoveryRequest = viewModelScope.launch {
            try {
                authUseCase.requestPasswordRecoveryForUser(identity.first, identity.second).collect { result ->
                    when (result) {
                        is Resource.Loading -> Unit
                        is Resource.Success -> {
                            if (identityKey == identity) {
                                mutableUiState.value = mutableUiState.value.copy(isLoading = false, requestSent = true)
                            }
                        }
                        is Resource.Error -> {
                            if (identityKey == identity) {
                                mutableUiState.value = mutableUiState.value.copy(
                                    isLoading = false,
                                    error = result.message ?: "Permintaan reset password gagal. Coba lagi.",
                                    requestSent = false,
                                )
                            }
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                if (identityKey == identity && mutableUiState.value.isLoading) {
                    mutableUiState.value = mutableUiState.value.copy(isLoading = false)
                }
            }
        }
    }
}
