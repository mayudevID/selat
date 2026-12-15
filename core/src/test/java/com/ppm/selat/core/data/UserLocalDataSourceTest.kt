package com.ppm.selat.core.data

import android.content.SharedPreferences
import com.ppm.selat.core.data.source.local.UserLocalDataSource
import com.ppm.selat.core.domain.model.UserData
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito

class UserLocalDataSourceTest {
    @Test
    fun logoutClearsCachedProfileAndPublishesUnauthenticatedProfile() {
        runBlocking {
            val preferences = Mockito.mock(SharedPreferences::class.java)
            val editor = Mockito.mock(SharedPreferences.Editor::class.java)
            Mockito.`when`(preferences.edit()).thenReturn(editor)
            Mockito.`when`(editor.remove(Mockito.anyString())).thenReturn(editor)
            Mockito.`when`(editor.putString(Mockito.anyString(), Mockito.anyString())).thenReturn(editor)

            val source = UserLocalDataSource(preferences)
            source.saveUserData(UserData(id = "account-a", name = "Account A")).first()
            assertEquals("Account A", source.getDataStream().value.name)

            source.removeUserData().first()

            assertNull(source.getDataStream().value.id)
            assertNull(source.getDataStream().value.name)
            Mockito.verify(editor).remove("DATA_USER")
        }
    }
}
