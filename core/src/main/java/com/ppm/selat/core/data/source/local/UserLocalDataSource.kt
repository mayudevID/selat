package com.ppm.selat.core.data.source.local

import android.content.SharedPreferences
import com.ppm.selat.core.domain.model.UserData
import com.ppm.selat.core.domain.model.BirthInformation
import com.ppm.selat.core.domain.result.Resource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.Serializable

class UserLocalDataSource(private val sharedPreferences: SharedPreferences) {

    companion object {
        private const val DATA_USER = "DATA_USER"
    }

    private val userDataStream = MutableStateFlow(UserData())

    init {
        // Remove the legacy plaintext password preference; no active feature reads it.
        sharedPreferences.edit().remove("PASSWD").apply()
        val data = sharedPreferences.getString(DATA_USER, null)
        if (data != null) {
            runCatching { Json.decodeFromString<UserDataStorage>(data).toDomain() }
                .getOrNull()?.let { userDataStream.value = it }
        }
    }

    fun getDataStream(): StateFlow<UserData> = userDataStream.asStateFlow()

    fun getSingleUserData(): UserData {
        return userDataStream.value
    }

    suspend fun saveUserData(newUserData: UserData): Flow<Resource<Boolean>> {
        return flow {
            try {
                val editor = sharedPreferences.edit()
                editor.putString(DATA_USER, Json.encodeToString(UserDataStorage.from(newUserData)))
                editor.apply()
                userDataStream.value = newUserData
                emit(Resource.Success(true))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emit(Resource.Error("Data pengguna tidak dapat disimpan."))
            }
        }.flowOn(Dispatchers.IO)
    }

    suspend fun removeUserData(): Flow<Resource<Boolean>> {
        return flow {
            userDataStream.value = UserData()
            try {
                val editor = sharedPreferences.edit()
                editor.remove(DATA_USER)
                editor.apply()
                emit(Resource.Success(true))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emit(Resource.Error("Data pengguna tidak dapat dihapus."))
            }
        }.flowOn(Dispatchers.IO)
    }

    @Serializable
    private data class UserDataStorage(
        val id: String? = null,
        val name: String? = null,
        val placeDateOfBirth: String? = null,
        val email: String? = null,
        val job: String? = null,
        val address: String? = null,
        val photoUrl: String? = null,
        val phone: String? = null,
        val pendingEmail: String? = null,
        val birthPlace: String? = null,
        val birthDate: String? = null,
    ) {
        fun toDomain() = UserData(
            id, name, placeDateOfBirth, email, job, address, photoUrl, phone, pendingEmail,
            BirthInformation.fromDatabase(birthPlace, birthDate)
        )

        companion object {
            fun from(user: UserData) = UserDataStorage(
                user.id, user.name, user.placeDateOfBirth, user.email,
                user.job, user.address, user.photoUrl, user.phone, user.pendingEmail,
                user.birthInformation?.birthPlace, user.birthInformation?.toDatabaseDate()
            )
        }
    }
}
