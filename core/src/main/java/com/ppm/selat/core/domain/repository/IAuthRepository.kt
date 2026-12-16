package com.ppm.selat.core.domain.repository

import com.ppm.selat.core.domain.result.Resource
import com.ppm.selat.core.domain.model.Car
import com.ppm.selat.core.domain.model.LoginData
import com.ppm.selat.core.domain.model.RegisterData
import com.ppm.selat.core.domain.model.UserData
import com.ppm.selat.core.domain.model.ProfileUpdate
import com.ppm.selat.core.domain.model.BirthInformation
import com.ppm.selat.core.domain.model.AuthenticationState
import com.ppm.selat.core.domain.model.TypeDataEdit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface IAuthRepository {
    fun signIn(loginData: LoginData) : Flow<Resource<Boolean>>
    fun signUp(registerData: RegisterData) : Flow<Resource<Boolean>>
    fun observeUser() : StateFlow<UserData>
    fun retrieveProfile(): Flow<Resource<UserData>>
    fun observeAuthentication() : Flow<Boolean>
    fun observeAuthenticationState(): Flow<AuthenticationState>
    fun signOut() : Flow<Resource<Boolean>>
    fun updateProfile(typeDataEdit: TypeDataEdit, data: String, pass: String) : Flow<Resource<Boolean>>
    fun updateProfile(update: ProfileUpdate): Flow<Resource<Boolean>>
    fun updateBirthInformation(information: BirthInformation): Flow<Resource<Boolean>>
    fun updatePhoto(photoUri: String) : Flow<Resource<String>>
    fun downloadAvatar(): Flow<Resource<ByteArray>>
    fun saveNewUserData(user: UserData): Flow<Resource<Boolean>>
    fun resetPassword(email: String): Flow<Resource<Boolean>>
    fun requestPasswordRecoveryForUser(userId: String, email: String): Flow<Resource<Boolean>>
    fun updatePassword(password: String): Flow<Resource<Boolean>>
    fun processAuthCallback(code: String, recoveryFlow: Boolean = false): Flow<Resource<Boolean>>
    fun refreshAuthIdentity(): Flow<Resource<Boolean>>
    fun getPIN() : Flow<Resource<String>>
    fun setPIN(PIN: String) : Flow<Resource<Boolean>>
    fun getHistoryLogin() : Flow<Resource<List<List<String>>>>
}
