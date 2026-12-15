package com.ppm.selat.core.data

import android.content.res.Resources
import com.ppm.selat.core.data.source.local.UserLocalDataSource
import com.ppm.selat.core.data.source.remote.AuthDataSource
import com.ppm.selat.core.data.source.remote.StorageDataSource
import com.ppm.selat.core.data.source.remote.UserFirestoreDataSource
import com.ppm.selat.core.data.source.remote.network.FirebaseResponse
import com.ppm.selat.core.domain.model.UserData
import com.ppm.selat.core.domain.result.Resource
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito

class AuthRepositoryTest {
    @Test
    fun updatingProfilePhotoPreservesEveryOtherProfileField() {
        runBlocking {
            val auth = Mockito.mock(AuthDataSource::class.java)
            val local = Mockito.mock(UserLocalDataSource::class.java)
            val profile = Mockito.mock(UserFirestoreDataSource::class.java)
            val storage = Mockito.mock(StorageDataSource::class.java)
            val user = UserData(
                id = "uid-1", name = "Name", placeDateOfBirth = "Jakarta", email = "a@example.com",
                job = "Engineer", address = "Old address", photoUrl = "old-url", phone = "123"
            )
            Mockito.`when`(auth.getUidUser()).thenReturn("uid-1")
            Mockito.`when`(local.getSingleUserData()).thenReturn(user)
            Mockito.`when`(storage.uploadProfilePicture("content://profile-photo", "uid-1"))
                .thenReturn(flowOf(FirebaseResponse.Success("new-url")))
            Mockito.`when`(profile.updatePhoto("new-url", "uid-1"))
                .thenReturn(flowOf(FirebaseResponse.Success(true)))
            val expectedUser = user.copy(photoUrl = "new-url")
            Mockito.`when`(local.saveUserData(expectedUser))
                .thenReturn(flowOf(Resource.Success(true)))

            val repository = AuthRepository(
                auth, local, profile, storage, Mockito.mock(Resources::class.java)
            )
            val emissions = repository.updatePhoto("content://profile-photo").toList()
            Mockito.verify(local).saveUserData(expectedUser)

            assertTrue(emissions.last() is Resource.Success)
            assertEquals(user.copy(photoUrl = "new-url"), expectedUser)
        }
    }
}
