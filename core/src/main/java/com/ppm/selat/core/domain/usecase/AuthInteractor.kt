package com.ppm.selat.core.domain.usecase

import com.ppm.selat.core.domain.model.LoginData
import com.ppm.selat.core.domain.model.RegisterData
import com.ppm.selat.core.domain.model.UserData
import com.ppm.selat.core.domain.model.ProfileUpdate
import com.ppm.selat.core.domain.model.BirthInformation
import com.ppm.selat.core.domain.repository.IAuthRepository
import com.ppm.selat.core.domain.model.TypeDataEdit

class AuthInteractor(private val authRepository: IAuthRepository): AuthUseCase {
    override fun signIn(loginData: LoginData) = authRepository.signIn(loginData)
    override fun signUp(registerData: RegisterData) = authRepository.signUp(registerData)
    override fun observeUser() = authRepository.observeUser()
    override fun retrieveProfile() = authRepository.retrieveProfile()
    override fun observeAuthentication() = authRepository.observeAuthentication()
    override fun observeAuthenticationState() = authRepository.observeAuthenticationState()
    override fun signOut() = authRepository.signOut()
    override fun updateProfile(typeDataEdit: TypeDataEdit, data: String, pass: String) = authRepository.updateProfile(typeDataEdit, data, pass)
    override fun updateProfile(update: ProfileUpdate) = authRepository.updateProfile(update)
    override fun updateBirthInformation(information: BirthInformation) = authRepository.updateBirthInformation(information)
    override fun updatePhoto(photoUri: String) = authRepository.updatePhoto(photoUri)
    override fun downloadAvatar() = authRepository.downloadAvatar()
    override fun saveNewUserData(user: UserData) = authRepository.saveNewUserData(user)
    override fun resetPassword(email: String) = authRepository.resetPassword(email)
    override fun requestPasswordRecoveryForUser(userId: String, email: String) = authRepository.requestPasswordRecoveryForUser(userId, email)
    override fun updatePassword(password: String) = authRepository.updatePassword(password)
    override fun processAuthCallback(code: String, recoveryFlow: Boolean) = authRepository.processAuthCallback(code, recoveryFlow)
    override fun refreshAuthIdentity() = authRepository.refreshAuthIdentity()
    override fun getPIN() = authRepository.getPIN()
    override fun setPIN(PIN: String) = authRepository.setPIN(PIN)
    override fun getHistoryLogin() = authRepository.getHistoryLogin()
}
