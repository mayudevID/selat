package com.ppm.selat.splash

import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
import com.ppm.selat.core.domain.usecase.AuthUseCase

class SplashViewModel(private val authUseCase: AuthUseCase) : ViewModel() {
    val authenticationState = authUseCase.observeAuthenticationState().asLiveData()
}
