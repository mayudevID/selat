package com.ppm.selat.profile

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
import com.ppm.selat.core.domain.usecase.AuthUseCase
import com.ppm.selat.core.domain.model.TypeDataEdit
import kotlinx.coroutines.flow.MutableStateFlow

class ProfileViewModel(private val authUseCase: AuthUseCase) : ViewModel() {
    var photoFlow = MutableStateFlow(Uri.parse(""))

    val userDataStream = authUseCase.observeUser().asLiveData()
    val authenticationState = authUseCase.observeAuthenticationState().asLiveData()
    fun signOut() = authUseCase.signOut().asLiveData()
    fun saveNewProfile() = authUseCase.updatePhoto(photoFlow.value.toString()).asLiveData()
    fun updateProfile(field: TypeDataEdit, value: String) =
        authUseCase.updateProfile(field, value, "").asLiveData()
    fun downloadAvatar() = authUseCase.downloadAvatar().asLiveData()
    fun updatePassword(password: String) = authUseCase.updatePassword(password).asLiveData()
    fun processAuthCallback(code: String) = authUseCase.processAuthCallback(code).asLiveData()
    fun retrieveProfile() = authUseCase.retrieveProfile().asLiveData()
}
