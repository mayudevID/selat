package com.ppm.selat.core.domain.usecase

import com.ppm.selat.core.domain.model.LoginData
import com.ppm.selat.core.domain.model.RegisterData
import com.ppm.selat.core.domain.model.UserData
import com.ppm.selat.core.domain.repository.IAuthRepository
import com.ppm.selat.core.domain.model.TypeDataEdit

class AuthInteractor(private val authRepository: IAuthRepository): AuthUseCase {
    override fun signIn(loginData: LoginData) = authRepository.signIn(loginData)
    override fun signUp(registerData: RegisterData) = authRepository.signUp(registerData)
    override fun observeUser() = authRepository.observeUser()
    override fun observeAuthentication() = authRepository.observeAuthentication()
    override fun signOut() = authRepository.signOut()
    override fun updateProfile(typeDataEdit: TypeDataEdit, data: String, pass: String) = authRepository.updateProfile(typeDataEdit, data, pass)
    override fun updatePhoto(photoUri: String) = authRepository.updatePhoto(photoUri)
    override fun saveNewUserData(user: UserData) = authRepository.saveNewUserData(user)
    override fun resetPassword(email: String) = authRepository.resetPassword(email)
    override fun getPIN() = authRepository.getPIN()
    override fun setPIN(PIN: String) = authRepository.setPIN(PIN)
    override fun getHistoryLogin() = authRepository.getHistoryLogin()
}
