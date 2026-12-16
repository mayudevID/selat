package com.ppm.selat.edit_profile

import com.ppm.selat.core.domain.model.TypeDataEdit
import com.ppm.selat.core.domain.model.UserData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EditProfileFeedbackTest {
    @Test fun `secure email request feedback explains both confirmations`() {
        assertEquals(
            "Tautan konfirmasi telah dikirim ke alamat email lama dan alamat email baru. Konfirmasikan kedua tautan untuk menyelesaikan perubahan email.",
            profileSaveSuccessMessage(TypeDataEdit.EMAIL, supabaseMode = true),
        )
    }

    @Test fun `profile save feedback and Firebase legacy email feedback stay compatible`() {
        assertEquals("Sukses disimpan", profileSaveSuccessMessage(TypeDataEdit.NAME, supabaseMode = true))
        assertEquals("Sukses disimpan", profileSaveSuccessMessage(TypeDataEdit.EMAIL, supabaseMode = false))
    }

    @Test fun `pending email is displayed separately from the current verified identity`() {
        val presentation = EmailChangePresentation.from(
            UserData(id = "user-a", email = "old@example.com", pendingEmail = "new@example.com")
        )
        assertEquals("old@example.com", presentation.verifiedEmail)
        assertEquals("Menunggu konfirmasi: new@example.com", presentation.pendingMessage)
    }

    @Test fun `no pending email leaves only the current identity`() {
        val presentation = EmailChangePresentation.from(UserData(email = "verified@example.com"))
        assertEquals("verified@example.com", presentation.verifiedEmail)
        assertNull(presentation.pendingMessage)
    }
}
