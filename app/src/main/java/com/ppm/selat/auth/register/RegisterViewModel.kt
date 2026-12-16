package com.ppm.selat.auth.register

import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
import com.ppm.selat.core.domain.model.RegisterData
import com.ppm.selat.core.domain.usecase.AuthUseCase
import com.ppm.selat.core.utils.AESEncryption
import com.ppm.selat.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

class RegisterViewModel(private val authUseCase: AuthUseCase) : ViewModel() {
    val nameFlow = MutableStateFlow("")
    val emailFlow = MutableStateFlow("")
    val passwordFlow = MutableStateFlow("")
    val cPasswordFlow = MutableStateFlow("")
    val PIN = MutableStateFlow("")

    fun registerAccount() = authUseCase.signUp(
        RegisterData(
            name = nameFlow.value,
            email = emailFlow.value,
            password = if (BuildConfig.SUPABASE_AUTH_ENABLED) passwordFlow.value
            else AESEncryption.encrypt(passwordFlow.value)!!,
            PIN = if (BuildConfig.SUPABASE_AUTH_ENABLED) "" else PIN.value
        )
    ).asLiveData()


    fun logoutForLogin() = authUseCase.signOut().asLiveData()
    suspend fun authenticationState() = authUseCase.observeAuthenticationState().first()
}
