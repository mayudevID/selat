package com.ppm.selat.core.data

import com.ppm.selat.core.domain.result.Resource
import android.content.ContentResolver
import android.content.res.Resources
import android.net.Uri
import com.ppm.selat.core.R
import com.ppm.selat.core.data.source.local.UserLocalDataSource
import com.ppm.selat.core.data.source.remote.AuthDataSource
import com.ppm.selat.core.data.source.remote.UserFirestoreDataSource
import com.ppm.selat.core.data.source.remote.StorageDataSource
import com.ppm.selat.core.data.source.remote.network.FirebaseResponse
import com.ppm.selat.core.domain.model.LoginData
import com.ppm.selat.core.domain.model.RegisterData
import com.ppm.selat.core.domain.model.UserData
import com.ppm.selat.core.domain.model.ProfileUpdate
import com.ppm.selat.core.domain.model.BirthInformation
import com.ppm.selat.core.domain.model.AuthenticationState
import com.ppm.selat.core.domain.repository.IAuthRepository
import com.ppm.selat.core.utils.TypeDataEdit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import java.util.Locale

class AuthRepository(
    private val authDataSource: AuthDataSource,
    private val userLocalDataSource: UserLocalDataSource,
    private val userFirestoreDataSource: UserFirestoreDataSource,
    private val storageDataSource: StorageDataSource,
    private val resources: Resources,
) : IAuthRepository {

    override fun signIn(loginData: LoginData): Flow<Resource<Boolean>> {
        return flow {
            emit(Resource.Loading())
            val result = authDataSource.loginToFirebase(loginData.email, loginData.password)
            when (val firebaseResponse = result.first()) {
                is FirebaseResponse.Success -> {
                    emit(Resource.Loading())
                    val userData =
                        userFirestoreDataSource.getUserDataFromFirestore(
                            firebaseResponse.data.user!!.uid,
                            loginData
                        )
                    when (val dataResult = userData.first()) {
                        is FirebaseResponse.Success -> {
                            emit(Resource.Loading())
                            val dataTemp = UserData(
                                id = dataResult.data.id,
                                name = dataResult.data["name"].toString(),
                                email = dataResult.data["email"].toString(),
                                photoUrl = dataResult.data["photoUrl"].toString(),
                                phone = dataResult.data["phone"].toString(),
                                placeDateOfBirth = dataResult.data["pdob"].toString(),
                                address = dataResult.data["address"].toString(),
                                job = dataResult.data["job"].toString()
                            )
                            val saveResult = userLocalDataSource.saveUserData(dataTemp)
                            when (val getResource = saveResult.first()) {
                                is Resource.Success -> {
                                    emit(Resource.Success(true))
                                }
                                is Resource.Error -> {
                                    emit(Resource.Error(getResource.message.toString()))
                                }
                                is Resource.Loading -> {

                                }
                            }
                        }
                        is FirebaseResponse.Error -> {
                            emit(Resource.Error(dataResult.errorMessage))
                        }
                        else -> {
                            emit(Resource.Error("Data user tidak ditemukan"))
                        }
                    }
                }
                is FirebaseResponse.Error -> {
                    emit(Resource.Error(firebaseResponse.errorMessage))
                }
                is FirebaseResponse.Empty -> emit(Resource.Error("Operasi tidak menghasilkan respons"))
            }
        }
    }

    override fun signUp(registerData: RegisterData): Flow<Resource<Boolean>> {
        return flow {
            emit(Resource.Loading())
            val result =
                authDataSource.registerToFirebase(registerData.email, registerData.password)
            when (val firebaseResponse = result.first()) {
                is FirebaseResponse.Success -> {
                    emit(Resource.Loading())
                    // Get Image
                    val resId = R.drawable.temp_pp
                    val targetPath = Uri.parse(
                        ContentResolver.SCHEME_ANDROID_RESOURCE + "://" + resources.getResourcePackageName(
                            resId
                        ) + '/' + resources.getResourceTypeName(resId) + '/' + resources.getResourceEntryName(
                            resId
                        )
                    )
                    // Firebase Upload to Storage FIRESTORE DATA STORE
                    val uploadProfilePicture = storageDataSource.uploadProfilePicture(
                        targetPath.toString(), firebaseResponse.data.user!!.uid
                    )
                    when (val resultUpload = uploadProfilePicture.first()) {
                        is FirebaseResponse.Success -> {
                            emit(Resource.Loading())
                            // Make UserData
                            val newUserData = UserData(
                                id = firebaseResponse.data.user!!.uid,
                                name = registerData.name,
                                email = registerData.email,
                                photoUrl = resultUpload.data,
                                phone = "Tidak ada data",
                                placeDateOfBirth = "Tidak ada data",
                                address = "Tidak ada data",
                                job = "Tidak ada data"
                            )
                            // UserData to Firestore
                            val save =
                                userFirestoreDataSource.createUserDataToFirestore(
                                    newUserData,
                                    registerData,
                                )
                            when (val saveResult = save.first()) {
                                is FirebaseResponse.Success -> {
                                    emit(Resource.Success(true))
                                }
                                is FirebaseResponse.Error -> {
                                    emit(Resource.Error(saveResult.errorMessage))
                                }
                                is FirebaseResponse.Empty -> emit(Resource.Error("Operasi tidak menghasilkan respons"))
                            }
                        }
                        is FirebaseResponse.Error -> {
                            emit(Resource.Error(resultUpload.errorMessage))
                        }
                        is FirebaseResponse.Empty -> emit(Resource.Error("Operasi tidak menghasilkan respons"))
                    }
                }
                is FirebaseResponse.Error -> {
                    emit(Resource.Error(firebaseResponse.errorMessage))
                }
                is FirebaseResponse.Empty -> {
                    emit(Resource.Error("Data tidak ditemukan"))
                }
            }
        }
    }

    override fun signOut(): Flow<Resource<Boolean>> {
        return flow {
            emit(Resource.Loading())
            when (val result = authDataSource.logoutFromFirebase().first()) {
                is FirebaseResponse.Success -> {
                    when (val cacheResult = userLocalDataSource.removeUserData().first()) {
                        is Resource.Success -> emit(Resource.Success(true))
                        is Resource.Error -> emit(Resource.Error(cacheResult.message ?: "Gagal menghapus data pengguna"))
                        is Resource.Loading -> emit(Resource.Error("Gagal menghapus data pengguna"))
                    }
                }
                is FirebaseResponse.Error -> emit(Resource.Error(result.errorMessage))
                is FirebaseResponse.Empty -> emit(Resource.Error("Sesi pengguna tidak tersedia"))
            }
        }
    }

    override fun updateProfile(typeDataEdit: TypeDataEdit, data: String, pass: String): Flow<Resource<Boolean>> {
        return flow {
            emit(Resource.Loading())
            val uid = authDataSource.getUidUser()
            val dataRes = userFirestoreDataSource.updateProfile(typeDataEdit, data, uid)
            when (val result = dataRes.first()) {
                is FirebaseResponse.Success -> {
                    emit(Resource.Loading())
                    val oldUserData = userLocalDataSource.getSingleUserData()
                    val newUserData = UserData(
                        id = oldUserData.id,
                        name = if (typeDataEdit == TypeDataEdit.NAME) data else oldUserData.name,
                        email = if (typeDataEdit == TypeDataEdit.EMAIL) data else oldUserData.email,
                        photoUrl = oldUserData.photoUrl,
                        phone = if (typeDataEdit == TypeDataEdit.PHONE) data else oldUserData.phone,
                        placeDateOfBirth = if (typeDataEdit == TypeDataEdit.PDOB) data else oldUserData.placeDateOfBirth,
                        address = if (typeDataEdit == TypeDataEdit.ADDRESS) data else oldUserData.address,
                        job = if (typeDataEdit == TypeDataEdit.JOB) data else oldUserData.job,
                    )
                    val saveLocal = userLocalDataSource.saveUserData(newUserData)
                    when (val resultSaveLocal = saveLocal.first()) {
                        is Resource.Success -> {
                            if (typeDataEdit == TypeDataEdit.EMAIL) {
                                val resultChangeEmail = authDataSource.changeEmail(data)
                                when (val resultChange = resultChangeEmail.first()) {
                                    is FirebaseResponse.Success -> {
                                        emit(Resource.Success(true))
                                    }
                                    is FirebaseResponse.Error -> {
                                        emit(Resource.Error(resultChange.errorMessage))
                                    }
                                    else -> {}
                                }
                            } else {
                                emit(Resource.Success(true))
                            }
                        }
                        is Resource.Error -> {
                            emit(Resource.Error(resultSaveLocal.message.toString()))
                        }
                        is Resource.Loading -> {}
                    }
                }
                is FirebaseResponse.Error -> {
                    emit(Resource.Error(result.errorMessage))
                }
                is FirebaseResponse.Empty -> emit(Resource.Error("Operasi tidak menghasilkan respons"))
            }
        }
    }

    override fun updateProfile(update: ProfileUpdate): Flow<Resource<Boolean>> = flow {
        emit(Resource.Error("Pembaruan profil atomik tersedia pada backend Supabase."))
    }

    override fun updateBirthInformation(information: BirthInformation): Flow<Resource<Boolean>> =
        updateProfile(TypeDataEdit.PDOB, firebaseBirthInformationValue(information, Locale.getDefault()), "")

    override fun updatePhoto(photoUri: String): Flow<Resource<String>> = flow {
        emit(Resource.Loading())
        val uid = authDataSource.getUidUser()
        val uploaded = storageDataSource.uploadProfilePicture(photoUri, uid).first()
        when (uploaded) {
            is FirebaseResponse.Success -> {
                when (val updated = userFirestoreDataSource.updatePhoto(uploaded.data, uid).first()) {
                    is FirebaseResponse.Success -> {
                        val saved = userLocalDataSource.saveUserData(
                            userLocalDataSource.getSingleUserData().copy(photoUrl = uploaded.data)
                        ).first()
                        when (saved) {
                            is Resource.Success -> emit(Resource.Success(uploaded.data))
                            is Resource.Error -> emit(Resource.Error(saved.message ?: "Gagal memperbarui profil"))
                            is Resource.Loading -> emit(Resource.Error("Gagal memperbarui profil"))
                        }
                    }
                    is FirebaseResponse.Error -> emit(Resource.Error(updated.errorMessage))
                    is FirebaseResponse.Empty -> emit(Resource.Error("Data profil tidak ditemukan"))
                }
            }
            is FirebaseResponse.Error -> emit(Resource.Error(uploaded.errorMessage))
            is FirebaseResponse.Empty -> emit(Resource.Error("Foto profil tidak dapat diunggah"))
        }
    }

    override fun downloadAvatar(): Flow<Resource<ByteArray>> = flow {
        emit(Resource.Error("Avatar private hanya tersedia pada Supabase migration environment."))
    }

    override fun saveNewUserData(user: UserData): Flow<Resource<Boolean>> {
        return flow {
            emit(Resource.Loading())
            val saveResult = userLocalDataSource.saveUserData(user)
            when (val getResource = saveResult.first()) {
                is Resource.Success -> {
                    emit(Resource.Success(true))
                }
                is Resource.Error -> {
                    emit(Resource.Error(getResource.message.toString()))
                }
                is Resource.Loading -> {

                }
            }
        }
    }

    override fun resetPassword(email: String): Flow<Resource<Boolean>> {
        return flow {
            emit(Resource.Loading())
            val resetPassword = authDataSource.resetPassword(email)
            when (val resetResult = resetPassword.first()) {
                is FirebaseResponse.Success -> {
                    emit(Resource.Success(true))
                }
                is FirebaseResponse.Error -> {
                    emit(Resource.Error(resetResult.errorMessage))
                }
                is FirebaseResponse.Empty -> emit(Resource.Error("Operasi tidak menghasilkan respons"))
            }
        }
    }

    override fun requestPasswordRecoveryForUser(userId: String, email: String): Flow<Resource<Boolean>> = flow {
        emit(Resource.Loading())
        val currentUserId = authDataSource.userId.value
        val currentEmail = authDataSource.currentUserEmail()
        if (currentUserId != userId || !currentEmail.equals(email.trim(), ignoreCase = true)) {
            emit(Resource.Error("Identitas pengguna berubah. Muat ulang akun lalu coba lagi."))
            return@flow
        }
        emitAll(resetPassword(email))
    }

    override fun updatePassword(password: String): Flow<Resource<Boolean>> = flow {
        emit(Resource.Loading())
        when (val result = authDataSource.updatePassword(password).first()) {
            is FirebaseResponse.Success -> emit(Resource.Success(true))
            is FirebaseResponse.Error -> emit(Resource.Error(result.errorMessage))
            is FirebaseResponse.Empty -> emit(Resource.Error("Sesi pengguna tidak tersedia"))
        }
    }

    override fun processAuthCallback(code: String, recoveryFlow: Boolean): Flow<Resource<Boolean>> = flow {
        emit(Resource.Error("Callback Supabase hanya berlaku pada migration environment."))
    }

    override fun refreshAuthIdentity(): Flow<Resource<Boolean>> = flow {
        emit(Resource.Error("Refresh identity hanya tersedia pada Supabase migration mode."))
    }

    override fun getPIN(): Flow<Resource<String>> {
        return flow {
            emit(Resource.Loading())
            val getData = userFirestoreDataSource.getPIN(authDataSource.getUidUser())
            when (val result = getData.first()) {
                is FirebaseResponse.Success -> {
                    emit(Resource.Success(result.data))
                }
                is FirebaseResponse.Error -> {
                    emit(Resource.Error(result.errorMessage))
                }
                is FirebaseResponse.Empty -> emit(Resource.Error("Operasi tidak menghasilkan respons"))
            }
        }
    }

    override fun setPIN(PIN: String): Flow<Resource<Boolean>> {
        return flow {
            emit(Resource.Loading())
            val getData = userFirestoreDataSource.setPIN(PIN, authDataSource.getUidUser())
            when (val result = getData.first()) {
                is FirebaseResponse.Success -> {
                    emit(Resource.Success(result.data))
                }
                is FirebaseResponse.Error -> {
                    emit(Resource.Error(result.errorMessage))
                }
                is FirebaseResponse.Empty -> emit(Resource.Error("Operasi tidak menghasilkan respons"))
            }
        }
    }

    override fun getHistoryLogin(): Flow<Resource<List<List<String>>>> {
        return flow {
            emit(Resource.Loading())
            val getData = userFirestoreDataSource.getHistoryLogin(authDataSource.getUidUser())
            when (val result = getData.first()) {
                is FirebaseResponse.Success -> {
                    val dataDoc = result.data.data as Map<*,*>
                    val dataNew = ArrayList<List<String>>()
                    dataDoc.map {
                        val dataTemp = it.value as List<*>
                        dataNew.add(listOf(dataTemp[0].toString(),  dataTemp[1].toString()))
                    }
                    emit(Resource.Success(dataNew))
                }
                is FirebaseResponse.Error -> {
                    emit(Resource.Error(result.errorMessage))
                }
                is FirebaseResponse.Empty -> emit(Resource.Error("Operasi tidak menghasilkan respons"))
            }
        }
    }

    override fun observeUser() = userLocalDataSource.getDataStream()

    override fun retrieveProfile(): Flow<Resource<UserData>> = flow {
        emit(Resource.Success(userLocalDataSource.getSingleUserData()))
    }

    override fun observeAuthentication() = authDataSource.userId.map { it != null }

    override fun observeAuthenticationState() = authDataSource.userId.map { userId ->
        userId?.let(AuthenticationState::Authenticated) ?: AuthenticationState.Unauthenticated
    }
}
